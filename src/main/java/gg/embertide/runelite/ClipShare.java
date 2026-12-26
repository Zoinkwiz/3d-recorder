package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import lombok.AllArgsConstructor;
import okhttp3.HttpUrl;

/**
 * Uploads a clip to embertide.gg when the player requests it or turns on "Upload every clip".
 * Party sessions use a separate guest device and never publish their preview credential or touch saved links.
 */
final class ClipShare
{
	static final String API = "https://api.embertide.gg";
	static final String SITE = "https://embertide.gg";
	/**
	 * Embertide's own storage, the only hosts a clip is sent to: the bucket in use, and the one that replaces it when
	 * the service moves to its new AWS account.
	 */
	static final Set<String> STORAGE_HOSTS = Set.of("embertide-media.s3.us-east-1.amazonaws.com",
		"embertide-prod-media-789165946529.s3.us-east-1.amazonaws.com");
	/** The size of every part of an upload but the last. */
	static final int PART = 6291456;
	private static final Map<String, String> JSON = Collections.singletonMap("content-type", "application/json");

	/** What a recording holds of the player's own screen: the interface, what is in it, the chatbox and clicks. */
	static final Set<String> SCREEN_ROWS = Set.of("osrs.inventory", "osrs.equipment", "osrs.spellbook", "osrs.interface",
		"osrs.widgets", "osrs.chatbox", "osrs.click");

	private static final class Row
	{
		String type;
	}

	private static boolean screenRow(String line, Gson gson)
	{
		try
		{
			Row row = gson.fromJson(line, Row.class);
			return row != null && row.type != null && SCREEN_ROWS.contains(row.type);
		}
		catch (JsonParseException e) { return false; }
	}

	/**
	 * The same clip without the player's own screen, for a link that shows the scene and not what was open in it.
	 * A clip file is gzipped lines, one row each; a line that is not a row is kept as it is.
	 */
	static byte[] withoutScreen(byte[] file, Gson gson) throws IOException
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream(file.length);
		try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(new ByteArrayInputStream(file)), StandardCharsets.UTF_8));
			GZIPOutputStream zip = new GZIPOutputStream(out))
		{
			for (String line; (line = in.readLine()) != null; )
			{
				if (screenRow(line, gson)) { continue; }
				zip.write(line.getBytes(StandardCharsets.UTF_8));
				zip.write('\n');
			}
		}
		return out.toByteArray();
	}

	/** Stop at the first interface row. No need to keep whole files in memory while waiting for confirmation. */
	static boolean holdsScreen(InputStream file, Gson gson) throws IOException
	{
		try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(file), StandardCharsets.UTF_8)))
		{
			for (String line; (line = in.readLine()) != null; )
			{
				if (screenRow(line, gson)) { return true; }
			}
		}
		return false;
	}

	/** One HTTP request, so the upload can be tested without a network. A body of null is an empty one. */
	interface Http
	{
		Answer send(String method, String url, Map<String, String> headers, byte[] body) throws IOException;
	}

	static final class Answer
	{
		final int status;
		final String body;

		Answer(int status, String body)
		{
			this.status = status;
			this.body = body == null ? "" : body;
		}
	}

	/** How many times one request is made before the upload is given up. */
	static final int TRIES = 3;

	private final Http sender;
	/**
	 * Every request goes through here: one that the network drops, or that the service answers with a fault of its own
	 * (500 and up), is made again at once, twice at most. Every step of an upload is safe to repeat:
	 * a begin for the same file resumes it, a part is stored under the same number, and a completion that was already
	 * done is told apart below. A refusal (400s) is an answer, and is not asked again.
	 */
	private final Http http = this::patiently;
	private final Gson gson;
	private final SecureRandom random = new SecureRandom();
	/** This client's device: kept by `devices` between sessions, asked for again when the service no longer knows it. */
	private String device;
	private final Devices devices;
	/** Whether the device is connected to an account, as `status()` last heard. */
	private volatile boolean connected;

	ClipShare(Http http, Gson gson)
	{
		this(http, gson, null);
	}

	ClipShare(Http http, Gson gson, Devices devices)
	{
		this.sender = http;
		this.gson = gson;
		this.devices = devices;
		this.device = devices == null ? null : devices.load();
	}

	private Answer patiently(String method, String url, Map<String, String> headers, byte[] body) throws IOException
	{
		IOException last = null;
		for (int attempt = 1; attempt <= TRIES; attempt++)
		{
			if (Thread.currentThread().isInterrupted()) { throw new IOException("The upload was stopped."); }
			try
			{
				Answer answer = sender.send(method, url, headers, body);
				if (answer.status < 500 || attempt == TRIES) { return answer; }
				last = new IOException("Embertide did not take the clip (" + answer.status + ").");
			}
			catch (IOException e)
			{
				last = new IOException("Embertide could not be reached. Check your connection and try again.", e);
				// A completion the network dropped may have been done: asked again, the service then knows no such upload.
				if (url.endsWith("/complete")) { completionAsked = true; }
			}
		}
		throw last;
	}

	/** A completion was sent and its answer lost, so "no such upload" on asking again means it was done. */
	private boolean completionAsked;

	/** How long a link made without an account lasts: the service removes the clip after this. */
	static final long LINK_MILLIS = 7L * 24 * 60 * 60 * 1000;

	/**
	 * A link and when it stops working, in milliseconds since 1970. A guest link carries the uploader's key, which
	 * stays on this computer; a link made while connected has none, the account holds the clip.
	 */
	@AllArgsConstructor
	static final class Link
	{
		final String url;
		final long expiresAt;
		final String recordingId;
		final String ownerKey;
	}

	/** Where this game's device key is kept between sessions: a file in the plugin's folder, never RuneLite's settings. */
	interface Devices
	{
		String load();

		void save(String token);
	}

	/** Told how far an upload is, 0 to 100, after each part. */
	interface Progress
	{
		void at(int percent);
	}

	@AllArgsConstructor
	private static final class Card
	{
		final String title;
		final String game = "osrs";
		final String source = "runelite-clip";
		final String filename;
		@SerializedName("duration_seconds") final Double durationSeconds;
	}

	private interface UploadTarget {}

	@AllArgsConstructor
	private static class Archive implements UploadTarget
	{
		@SerializedName("client_id") final String clientId;
		final Card card;
	}

	private static final class GuestArchive extends Archive
	{
		@SerializedName("preview_token_hash") final String previewTokenHash;
		@SerializedName("owner_key_hash") final String ownerKeyHash;

		GuestArchive(String clientId, Card card, String preview, String owner)
		{
			super(clientId, card);
			previewTokenHash = hex(sha256(preview.getBytes(StandardCharsets.UTF_8)));
			ownerKeyHash = hex(sha256(owner.getBytes(StandardCharsets.UTF_8)));
		}
	}

	private static final class ShareResponse
	{
		@SerializedName("recording_id") String recordingId;
		String generation;
		String token;
		@SerializedName("expires_at") Long expiresAt;
	}

	@AllArgsConstructor
	private static final class ShareCopy implements UploadTarget
	{
		@SerializedName("recording_id") final String recordingId;
		final String generation;
	}

	/** Upload the clip and answer its link. Blocks; call it off the client thread. */
	synchronized String share(byte[] file, String title, String fileName) throws IOException
	{
		return upload(file, title, fileName, 0, percent -> { }).url;
	}

	/**
	 * Upload the clip, telling `progress` as each part lands, and answer its link. Not connected to an account, it is a
	 * guest upload that lasts a week, with the uploader's key kept here: the link only plays it, and the key alone
	 * saves it to an account, deletes it or renames it. Connected (`connected()`), it is kept in the account and the
	 * link is the account's own share link.
	 */
	synchronized Link upload(byte[] file, String title, String fileName, double seconds, Progress progress) throws IOException
	{
		if (file.length == 0) { throw new IOException("The clip is empty."); }
		long started = System.currentTimeMillis();
		Card card = new Card(clip(title, 200), clip(fileName, 255),
			Double.isFinite(seconds) && seconds > 0 ? seconds : null);
		if (connected)
		{
			Archive target = new Archive(clientId(), card);
			String recording = send("archive", target, file, contentHash(file), percent -> progress.at(percent / 2));
			ShareResponse shared = asDevice("/media/guest/shares", target, ShareResponse.class);
			if (empty(shared.recordingId) || empty(shared.generation) || empty(shared.token))
			{
				throw new IOException("The service gave no share link.");
			}
			ShareCopy copy = new ShareCopy(shared.recordingId, shared.generation);
			send("share_copy", copy, file, null, percent -> progress.at(50 + percent / 2));
			progress.at(100);
			long expires = shared.expiresAt == null ? started + SHARE_MILLIS : shared.expiresAt * 1000;
			return new Link(SITE + "/watch/?share=" + shared.token, expires, recording, null);
		}
		Guest guest = guest(card, file, progress);
		return new Link(SITE + "/replay/" + guest.id + "#claim=" + guest.preview, started + LINK_MILLIS, guest.id, guest.owner);
	}

	@AllArgsConstructor
	static final class Guest
	{
		final String id, preview, owner;
	}

	synchronized Guest party(byte[] file) throws IOException
	{
		if (devices != null || connected) { throw new IOException("Party sharing requires a separate guest device."); }
		return guest(new Card("Party replay", "party.e4d", null), file, ignored -> { });
	}

	private Guest guest(Card card, byte[] file, Progress progress) throws IOException
	{
		String preview = token(), owner = token();
		GuestArchive target = new GuestArchive(clientId(), card, preview, owner);
		String recording = send("archive", target, file, contentHash(file), progress);
		progress.at(100);
		return new Guest(recording, preview, owner);
	}

	@AllArgsConstructor
	private static final class PartyReadRequest
	{
		@SerializedName("recording_id") final String recordingId;
		final String part = "archive";
		@SerializedName("preview_token") final String previewToken;
	}

	private static final class PartyReadResponse
	{
		@SerializedName("recording_id") String recordingId;
		String part;
		@SerializedName("expires_in") Integer expiresIn;
		String url;
	}

	/** Only the host can exchange the private preview credential for a short read grant. */
	synchronized String partyRead(Guest guest) throws IOException
	{
		PartyReadRequest request = new PartyReadRequest(guest.id, guest.preview);
		Answer answer = http.send("POST", API + "/media/guest/read", JSON, bytes(request));
		PartyReadResponse grant = read(answer, PartyReadResponse.class);
		if (!guest.id.equals(grant.recordingId) || !"archive".equals(grant.part)
			|| grant.expiresIn == null || grant.expiresIn < 1 || grant.expiresIn > 60 || empty(grant.url))
		{
			throw new IOException("Unexpected party read grant.");
		}
		return grant.url;
	}

	/** How long an account's share link lasts unless the service says. */
	static final long SHARE_MILLIS = 30L * 24 * 60 * 60 * 1000;

	/** Each new link needs a fresh upload, even for the same clip, so its owner keeps the matching key. */
	private String clientId()
	{
		byte[] id = new byte[16];
		random.nextBytes(id);
		return "clip-" + hex(id);
	}

	private String token()
	{
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	@AllArgsConstructor
	private static final class BeginUpload
	{
		final String kind;
		final int bytes;
		@SerializedName("content_sha256") final String contentSha256;
		final UploadTarget target;
	}

	private static final class UploadResponse
	{
		String status;
		@SerializedName("recording_id") String recordingId;
		@SerializedName("upload_id") String uploadId;
	}

	@AllArgsConstructor
	private static final class PartRequest
	{
		@SerializedName("part_number") final int partNumber;
		final String sha256;
	}

	private static final class SignedPart
	{
		String url;
		Map<String, String> headers;
	}

	/** The upload address the service gave, only when it is Embertide's own storage over HTTPS. */
	static String storage(String url) throws IOException
	{
		HttpUrl parsed = HttpUrl.parse(url);
		if (parsed == null || !parsed.isHttps() || parsed.port() != 443 || !STORAGE_HOSTS.contains(parsed.host())
			|| !parsed.encodedUsername().isEmpty() || !parsed.encodedPassword().isEmpty())
		{
			throw new IOException("The service gave an upload address that is not Embertide's.");
		}
		return parsed.toString();
	}

	/** An empty request, or a successful response where only the HTTP status matters. */
	private static final class Empty {}

	/** One file up: begin, each part straight to storage, complete. Answers the recording it belongs to. */
	private String send(String kind, UploadTarget target, byte[] file, String contentSha256, Progress progress) throws IOException
	{
		BeginUpload begin = new BeginUpload(kind, file.length, contentSha256, target);
		UploadResponse begun = asDevice("/media/guest/uploads", begin, UploadResponse.class);
		if ("already_uploaded".equals(begun.status)) { throw new IOException("This clip already has a link."); }
		if (empty(begun.recordingId) || empty(begun.uploadId)) { throw new IOException("The upload did not start."); }
		String path = "/media/guest/uploads/" + begun.uploadId;
		progress.at(0);
		for (int number = 1, at = 0; at < file.length; number++, at += PART)
		{
			byte[] part = Arrays.copyOfRange(file, at, Math.min(file.length, at + PART));
			PartRequest ask = new PartRequest(number, Base64.getEncoder().encodeToString(sha256(part)));
			SignedPart signed = asDevice(path + "/parts", ask, SignedPart.class);
			if (empty(signed.url)) { throw new IOException("The service gave no upload address."); }
			String address = storage(signed.url);
			Map<String, String> headers = signed.headers == null ? Collections.emptyMap() : signed.headers;
			Answer stored = http.send("PUT", address, headers, part);
			if (stored.status != 200) { throw new IOException("The clip could not be stored (" + stored.status + ")."); }
			progress.at((int) Math.min(99, 100L * Math.min(file.length, at + PART) / file.length));
		}
		completionAsked = false;
		try { asDevice(path + "/complete", new Empty(), Empty.class); }
		catch (Refusal e)
		{
			if (!completionAsked || !"upload_not_found".equals(e.code)) { throw e; }
		}
		return begun.recordingId;
	}

	@AllArgsConstructor
	private static final class RemoveRequest
	{
		@SerializedName("owner_key") final String ownerKey;
	}

	/** Take a guest link's clip down now, with the uploader's key. */
	synchronized void remove(String recordingId, String ownerKey) throws IOException
	{
		RemoveRequest body = new RemoveRequest(ownerKey);
		Answer answer = http.send("POST", API + "/media/guest/recordings/" + recordingId + "/remove", JSON, bytes(body));
		// Gone already (expired, or removed before) is what was asked for.
		if (answer.status == 404) { return; }
		read(answer, Empty.class);
	}

	/** Whether this game is connected to an Embertide account, until when, and how full the account is. */
	@AllArgsConstructor
	static final class Status
	{
		final boolean connected;
		final long usedBytes;
		final long quotaBytes;
		final long expiresAt;
	}

	private static final class StatusResponse
	{
		boolean connected;
		@SerializedName("used_bytes") Long usedBytes;
		@SerializedName("quota_bytes") Long quotaBytes;
		@SerializedName("expires_at") long expiresAt;
	}

	/** Ask the service whether this game is connected; links follow the answer. */
	synchronized Status status() throws IOException
	{
		StatusResponse status = asDevice("/media/guest/devices/status", new Empty(), StatusResponse.class);
		if (status.connected && (status.usedBytes == null || status.quotaBytes == null))
		{
			throw new IOException("The service gave no account storage details.");
		}
		connected = status.connected;
		return new Status(connected, connected ? status.usedBytes : 0, connected ? status.quotaBytes : 0, status.expiresAt * 1000);
	}

	private static final class ConnectResponse
	{
		String code;
	}

	/** A one-time code for embertide.gg/connect, where the player connects this game to their account. */
	synchronized String connectCode() throws IOException
	{
		String code = asDevice("/media/guest/devices/connect", new Empty(), ConnectResponse.class).code;
		if (empty(code)) { throw new IOException("The service gave no code."); }
		return code;
	}

	/** Forget the device: the game is no longer connected and makes guest links again. */
	synchronized void disconnect()
	{
		device = null;
		connected = false;
		if (devices != null) { devices.save(null); }
	}

	boolean connected()
	{
		return connected;
	}

	private static final class DeviceRequest
	{
		final String game = "osrs";
	}

	private static final class DeviceResponse
	{
		@SerializedName("device_token") String deviceToken;
	}

	/** A call as this client's device. A device the service no longer knows is asked for again, once. */
	private <T> T asDevice(String path, Object body, Class<T> responseType) throws IOException
	{
		for (int attempt = 0; ; attempt++)
		{
			if (device == null)
			{
				Answer created = http.send("POST", API + "/media/guest/devices", JSON, bytes(new DeviceRequest()));
				DeviceResponse registration = read(created, DeviceResponse.class);
				if (empty(registration.deviceToken)) { throw new IOException("The service gave this client no key."); }
				device = registration.deviceToken;
				connected = false;
				if (devices != null) { devices.save(device); }
			}
			Map<String, String> headers = new LinkedHashMap<>(JSON);
			headers.put("x-device-token", device);
			Answer answer = http.send("POST", API + path, headers, bytes(body));
			try { return read(answer, responseType); }
			catch (Refusal e)
			{
				// A refusal for any other reason must leave the player's device connected.
				if (answer.status != 403 || attempt != 0 || !"device_not_valid".equals(e.code)) { throw e; }
				disconnect();
			}
		}
	}

	private static final class ErrorResponse
	{
		String error;
	}

	private static final class Refusal extends IOException
	{
		final String code;

		Refusal(String code, int status)
		{
			super(refusal(code, status));
			this.code = code;
		}
	}

	private <T> T read(Answer answer, Class<T> responseType) throws IOException
	{
		try
		{
			if (answer.status != 200)
			{
				ErrorResponse failure = gson.fromJson(answer.body, ErrorResponse.class);
				throw new Refusal(failure == null || failure.error == null ? "" : failure.error, answer.status);
			}
			T response = gson.fromJson(answer.body, responseType);
			if (response != null) { return response; }
		}
		catch (JsonParseException e) { /* Report only the HTTP status for an unreadable response. */ }
		throw new Refusal("", answer.status);
	}

	/** Why not, in words a player can act on. */
	static String refusal(String code, int status)
	{
		switch (code)
		{
			case "guest_limit_reached":
			case "daily_limit_reached":
				return "You have made as many links as one day allows. Try again tomorrow.";
			case "guest_capacity_reached":
				return "Embertide is not taking new clips right now. Try again later.";
			case "file_too_large":
				return "This clip is too big to share.";
			case "quota_exceeded":
				return "Your Embertide account is full. Remove recordings from it or disconnect to upload as a guest.";
			case "not_a_recording":
				return "This file is not a recording.";
			case "device_already_connected":
				return "This game is already connected to an Embertide account.";
			default:
				return "Embertide did not take the clip (" + (code.isEmpty() ? String.valueOf(status) : code) + ").";
		}
	}

	private byte[] bytes(Object object)
	{
		// Only the share copy needs an explicit null content_sha256. Keep optional card fields omitted.
		Gson writer = object instanceof BeginUpload && ((BeginUpload) object).target instanceof ShareCopy
			? gson.newBuilder().serializeNulls().create() : gson;
		return writer.toJson(object).getBytes(StandardCharsets.UTF_8);
	}

	private static String clip(String words, int most)
	{
		String value = words == null ? "" : words;
		return value.length() <= most ? value : value.substring(0, most);
	}

	private static boolean empty(String value)
	{
		return value == null || value.isEmpty();
	}

	static byte[] sha256(byte[] bytes)
	{
		try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
		catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
	}

	/**
	 * The hash a clip's card carries: of its text, not of its gzipped bytes. It names the recording on every device, and
	 * each one checks the text it unpacked against it, so a hash of the zipped file never matches.
	 */
	static String contentHash(byte[] file) throws IOException
	{
		try (InputStream text = new GZIPInputStream(new ByteArrayInputStream(file)))
		{
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] buffer = new byte[64 * 1024];
			for (int read; (read = text.read(buffer)) > 0; ) { digest.update(buffer, 0, read); }
			return hex(digest.digest());
		}
		catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
	}

	static String hex(byte[] bytes)
	{
		StringBuilder out = new StringBuilder(bytes.length * 2);
		for (byte b : bytes) { out.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16)); }
		return out.toString();
	}
}
