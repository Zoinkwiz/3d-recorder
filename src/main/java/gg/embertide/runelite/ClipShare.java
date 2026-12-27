package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import gg.embertide.runelite.viewer.ClipThumbnail;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
	static final String POSTER_PATTERN = "[a-z0-9]{1,8}\\.[A-Za-z0-9_-]{16}\\.[A-Za-z0-9_-]{64,512}";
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

	private static String rowType(String line, Gson gson)
	{
		try
		{
			Row row = gson.fromJson(line, Row.class);
			return row != null && row.type != null ? row.type : "";
		}
		catch (JsonParseException e) { return ""; }
	}

	/** The optional parts of a recording. Detect them locally, then filter by the player's choices before hashing. */
	@AllArgsConstructor
	static final class Parts
	{
		final boolean screen;
		final boolean microphone;
	}

	static byte[] forUpload(byte[] file, Gson gson, Parts include) throws IOException
	{
		return forUpload(file, gson, include, null);
	}

	private static byte[] forUpload(byte[] file, Gson gson, Parts include, byte[] thumbnail) throws IOException
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream(file.length);
		try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(new ByteArrayInputStream(file)), StandardCharsets.UTF_8));
			GZIPOutputStream zip = new GZIPOutputStream(out))
		{
			for (String line; (line = in.readLine()) != null; )
			{
				String type = rowType(line, gson);
				if ((!include.microphone && RowTypes.MICROPHONE.equals(type)) || (type.isEmpty() && line.contains("\"pcm16le\""))
					|| (!include.screen && SCREEN_ROWS.contains(type))) { continue; }
				zip.write(line.getBytes(StandardCharsets.UTF_8));
				zip.write('\n');
			}
		}
		byte[] gzip = out.toByteArray();
		// RFC 1952 FEXTRA, one ET subfield. GZIPOutputStream emits a ten-byte header
		// without flags. Only change that layout. A fresh gzip drops any imported image,
		// and the still never enters the recording rows, their hash or a Studio edit.
		if (thumbnail == null || gzip[3] != 0) { return gzip; }
		ByteBuffer framed = ByteBuffer.allocate(gzip.length + 6 + thumbnail.length).order(ByteOrder.LITTLE_ENDIAN);
		framed.put(gzip, 0, 10).put(3, (byte) 4);
		framed.putShort((short) (thumbnail.length + 4)).put((byte) 'E').put((byte) 'T');
		framed.putShort((short) thumbnail.length).put(thumbnail).put(gzip, 10, gzip.length - 10);
		return framed.array();
	}

	/** The two kinds of rows may appear in either order. Do not retain the file while awaiting consent. */
	static Parts contents(InputStream file, Gson gson) throws IOException
	{
		boolean screen = false, microphone = false;
		try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(file), StandardCharsets.UTF_8)))
		{
			for (String line; (line = in.readLine()) != null; )
			{
				String type = rowType(line, gson);
				screen |= SCREEN_ROWS.contains(type);
				microphone |= RowTypes.MICROPHONE.equals(type);
				if (screen && microphone) { break; }
			}
		}
		return new Parts(screen, microphone);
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

	private static final class VoiceShare extends Archive
	{
		@SerializedName("voice_included") final boolean voiceIncluded = true;

		VoiceShare(Archive target)
		{
			super(target.clientId, target.card);
		}
	}

	private static final class ShareResponse
	{
		@SerializedName("recording_id") String recordingId;
		@SerializedName("voice_included") JsonElement voiceIncluded;
		String generation;
		String token;
		@SerializedName("expires_at") Long expiresAt;

		boolean confirmsVoice(boolean requested)
		{
			// Older servers omit this field. Gson's boolean adapter would also accept a string.
			if (voiceIncluded == null) { return !requested; }
			return voiceIncluded.isJsonPrimitive() && voiceIncluded.getAsJsonPrimitive().isBoolean()
				&& voiceIncluded.getAsBoolean() == requested;
		}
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
		return upload(file, title, fileName, seconds, new Parts(true, false), progress);
	}

	synchronized Link upload(byte[] file, String title, String fileName, double seconds, Parts include, Progress progress) throws IOException
	{
		return upload(file, title, fileName, seconds, include, null, progress);
	}

	synchronized Link upload(byte[] file, String title, String fileName, double seconds, Parts include,
		byte[] thumbnail, Progress progress) throws IOException
	{
		if (file.length == 0) { throw new IOException("The clip is empty."); }
		if (thumbnail != null && (thumbnail.length == 0 || thumbnail.length > ClipThumbnail.MAX_BYTES)) { thumbnail = null; }
		file = forUpload(file, gson, include, thumbnail);
		long started = System.currentTimeMillis();
		Card card = new Card(clip(title, 200), clip(fileName, 255),
			Double.isFinite(seconds) && seconds > 0 ? seconds : null);
		if (connected)
		{
			Archive target = new Archive(clientId(), card);
			UploadResponse archive = begin("archive", target, file, contentHash(file));
			// Reserve the recording first so archive limits apply, but send no audio until the
			// service confirms that this exact share generation is marked as including voice.
			ShareResponse shared;
			try
			{
				shared = asDevice("/media/guest/shares", include.microphone ? new VoiceShare(target) : target, ShareResponse.class);
				if (!archive.recordingId.equals(shared.recordingId) || empty(shared.generation) || empty(shared.token))
				{
					throw new IOException("The service gave no matching share link.");
				}
				if (!shared.confirmsVoice(include.microphone))
				{
					throw new IOException("Microphone sharing was not confirmed. Try again without microphone audio.");
				}
			}
			catch (IOException e)
			{
				try { asDevice("/media/guest/uploads/" + archive.uploadId + "/abort", new Empty(), Empty.class); }
				catch (IOException cleanup) { e.addSuppressed(cleanup); }
				if (include.microphone && e instanceof Refusal && "media_invalid_request".equals(((Refusal) e).code))
				{
					throw new IOException("Microphone sharing is unavailable. Try again without microphone audio.", e);
				}
				throw e;
			}
			send(archive, file, percent -> progress.at(percent / 2));
			ShareCopy copy = new ShareCopy(shared.recordingId, shared.generation);
			send(begin("share_copy", copy, file, null), file, percent -> progress.at(50 + percent / 2));
			progress.at(100);
			long expires = shared.expiresAt == null ? started + SHARE_MILLIS : shared.expiresAt * 1000;
			return new Link(SITE + "/watch/?share=" + shared.token, expires, shared.recordingId, null);
		}
		Guest guest = guest(card, file, progress);
		String poster = thumbnail == null ? "" : posterQuery(guest);
		return new Link(SITE + "/replay/" + guest.id + poster + "#claim=" + guest.preview, started + LINK_MILLIS, guest.id, guest.owner);
	}

	private static final class PosterResponse
	{
		String poster;
	}

	/** The fragment stays private. Only an image-specific ticket may go before it. */
	private String posterQuery(Guest guest)
	{
		if (!guest.id.matches("[A-Za-z0-9_-]{1,64}")) { return ""; }
		try
		{
			Answer answer = sender.send("POST", SITE + "/api/recordings/" + guest.id + "/poster",
				Map.of("content-type", "application/json", "Origin", SITE), bytes(Map.of("token", guest.preview)));
			if (answer.status != 200 || answer.body.length() > 1024) { return ""; }
			PosterResponse result = gson.fromJson(answer.body, PosterResponse.class);
			if (result != null && result.poster != null && result.poster.matches(POSTER_PATTERN))
			{
				return "?poster=" + result.poster;
			}
		}
		catch (IOException | RuntimeException ignored) { /* A preview failure must never lose a working link. */ }
		return "";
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
		UploadResponse archive = begin("archive", target, file, contentHash(file));
		send(archive, file, progress);
		progress.at(100);
		return new Guest(archive.recordingId, preview, owner);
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

	private UploadResponse begin(String kind, UploadTarget target, byte[] file, String contentSha256) throws IOException
	{
		BeginUpload begin = new BeginUpload(kind, file.length, contentSha256, target);
		UploadResponse begun = asDevice("/media/guest/uploads", begin, UploadResponse.class);
		if ("already_uploaded".equals(begun.status)) { throw new IOException("This clip already has a link."); }
		if (empty(begun.recordingId) || empty(begun.uploadId)) { throw new IOException("The upload did not start."); }
		return begun;
	}

	/** Send each part straight to storage, then mark the upload complete. */
	private void send(UploadResponse begun, byte[] file, Progress progress) throws IOException
	{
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
