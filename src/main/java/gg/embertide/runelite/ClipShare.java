package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Uploads a clip at the player's request. Party sessions use a separate guest device and
 * never publish their preview credential or touch the player's saved links.
 */
final class ClipShare
{
	static final String API = "https://api.embertide.gg";
	static final String SITE = "https://embertide.gg";
	/** The size of every part of an upload but the last. */
	static final int PART = 6291456;
	private static final Map<String, String> JSON = Collections.singletonMap("content-type", "application/json");

	/** What a recording holds of the player's own screen: the interface, what is in it, the chatbox and clicks. */
	static final Set<String> SCREEN_ROWS = Set.of("osrs.inventory", "osrs.equipment", "osrs.spellbook", "osrs.interface",
		"osrs.widgets", "osrs.chatbox", "osrs.click");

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
				String type = "";
				try
				{
					JsonObject row = gson.fromJson(line, JsonObject.class);
					type = row == null ? "" : text(row, "type");
				}
				catch (RuntimeException e) { /* Kept as it is. */ }
				if (SCREEN_ROWS.contains(type)) { continue; }
				zip.write(line.getBytes(StandardCharsets.UTF_8));
				zip.write('\n');
			}
		}
		return out.toByteArray();
	}

	/** Whether a clip holds any of the player's own screen, so asking what a link shows has an answer to give. */
	static boolean holdsScreen(byte[] file, Gson gson) throws IOException
	{
		try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(new ByteArrayInputStream(file)), StandardCharsets.UTF_8)))
		{
			for (String line; (line = in.readLine()) != null; )
			{
				if (!line.contains("\"type\"")) { continue; }
				try
				{
					JsonObject row = gson.fromJson(line, JsonObject.class);
					if (row != null && SCREEN_ROWS.contains(text(row, "type"))) { return true; }
				}
				catch (RuntimeException e) { /* Not a row. */ }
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
	static final class Link
	{
		final String url;
		final long expiresAt;
		final String recordingId;
		final String ownerKey;

		Link(String url, long expiresAt, String recordingId, String ownerKey)
		{
			this.url = url;
			this.expiresAt = expiresAt;
			this.recordingId = recordingId;
			this.ownerKey = ownerKey;
		}

		/** The link the uploader opens: it also offers to save the clip to their account. */
		String ownLink()
		{
			return ownerKey == null ? url : url + "&key=" + ownerKey;
		}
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

	/** Upload the clip and answer its link. Blocks; call it off the client thread. */
	synchronized String share(byte[] file, String title, String fileName) throws IOException
	{
		return upload(file, title, fileName, percent -> { }).url;
	}

	/**
	 * Upload the clip, telling `progress` as each part lands, and answer its link. Not connected to an account, it is a
	 * guest upload that lasts a week, with the uploader's key kept here: the link only plays it, and the key alone
	 * saves it to an account, deletes it or renames it. Connected (`connected()`), it is kept in the account and the
	 * link is the account's own share link.
	 */
	synchronized Link upload(byte[] file, String title, String fileName, Progress progress) throws IOException
	{
		if (file.length == 0) { throw new IOException("The clip is empty."); }
		long started = System.currentTimeMillis();
		JsonObject card = new JsonObject();
		card.addProperty("title", clip(title, 200));
		card.addProperty("game", "osrs");
		card.addProperty("source", "runelite-clip");
		card.addProperty("filename", clip(fileName, 255));
		// A fresh id each time: a second link for the same clip is a second upload, never the first one without its key.
		byte[] id = new byte[16];
		random.nextBytes(id);
		String clientId = "clip-" + hex(id);
		JsonObject target = new JsonObject();
		target.addProperty("client_id", clientId);
		target.add("card", card);
		if (connected)
		{
			String recording = send("archive", target, file, hex(sha256(file)), percent -> progress.at(percent / 2));
			JsonObject share = new JsonObject();
			share.addProperty("client_id", clientId);
			share.add("card", card);
			JsonObject shared = asDevice("/media/guest/shares", share);
			JsonObject copy = new JsonObject();
			copy.addProperty("recording_id", text(shared, "recording_id"));
			copy.addProperty("generation", text(shared, "generation"));
			send("share_copy", copy, file, null, percent -> progress.at(50 + percent / 2));
			progress.at(100);
			long expires = shared.has("expires_at") ? shared.get("expires_at").getAsLong() * 1000 : started + SHARE_MILLIS;
			return new Link(SITE + "/watch/?share=" + text(shared, "token"), expires, recording, null);
		}
		Guest guest = guest(target, file, progress);
		return new Link(SITE + "/replay/" + guest.id + "#claim=" + guest.preview, started + LINK_MILLIS, guest.id, guest.owner);
	}

	static final class Guest
	{
		final String id, preview, owner;

		Guest(String id, String preview, String owner)
		{
			this.id = id;
			this.preview = preview;
			this.owner = owner;
		}
	}

	synchronized Guest party(byte[] file) throws IOException
	{
		if (devices != null || connected) throw new IOException("Party sharing requires a separate guest device.");
		JsonObject card = new JsonObject();
		card.addProperty("title", "Party replay");
		card.addProperty("game", "osrs");
		card.addProperty("source", "runelite-clip");
		card.addProperty("filename", "party.e4d");
		JsonObject target = new JsonObject();
		byte[] id = new byte[16];
		random.nextBytes(id);
		target.addProperty("client_id", "clip-" + hex(id));
		target.add("card", card);
		return guest(target, file, ignored -> { });
	}

	private Guest guest(JsonObject target, byte[] file, Progress progress) throws IOException
	{
		String preview = token(), owner = token();
		target.addProperty("preview_token_hash", hex(sha256(preview.getBytes(StandardCharsets.UTF_8))));
		target.addProperty("owner_key_hash", hex(sha256(owner.getBytes(StandardCharsets.UTF_8))));
		String recording = send("archive", target, file, hex(sha256(file)), progress);
		progress.at(100);
		return new Guest(recording, preview, owner);
	}

	/** Only the host can exchange the private preview credential for a short read grant. */
	synchronized String partyRead(Guest guest) throws IOException
	{
		JsonObject body = new JsonObject();
		body.addProperty("recording_id", guest.id);
		body.addProperty("part", "archive");
		body.addProperty("preview_token", guest.preview);
		JsonObject answer = read(http.send("POST", API + "/media/guest/read", JSON, bytes(body)));
		if (!guest.id.equals(text(answer, "recording_id")) || !"archive".equals(text(answer, "part"))
			|| !answer.has("expires_in") || answer.get("expires_in").getAsInt() > 60)
		{
			throw new IOException("Unexpected party read grant.");
		}
		return text(answer, "url");
	}

	/** How long an account's share link lasts unless the service says. */
	static final long SHARE_MILLIS = 30L * 24 * 60 * 60 * 1000;

	private String token()
	{
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** One file up: begin, each part straight to storage, complete. Answers the recording it belongs to. */
	private String send(String kind, JsonObject target, byte[] file, String contentSha256, Progress progress) throws IOException
	{
		JsonObject begin = new JsonObject();
		begin.addProperty("kind", kind);
		begin.addProperty("bytes", file.length);
		if (contentSha256 == null) { begin.add("content_sha256", com.google.gson.JsonNull.INSTANCE); }
		else { begin.addProperty("content_sha256", contentSha256); }
		begin.add("target", target);
		JsonObject begun = asDevice("/media/guest/uploads", begin);
		String recording = text(begun, "recording_id");
		if ("already_uploaded".equals(text(begun, "status"))) { throw new IOException("This clip already has a link."); }
		String upload = text(begun, "upload_id");
		if (recording.isEmpty() || upload.isEmpty()) { throw new IOException("The upload did not start."); }
		progress.at(0);
		for (int number = 1, at = 0; at < file.length; number++, at += PART)
		{
			byte[] part = Arrays.copyOfRange(file, at, Math.min(file.length, at + PART));
			JsonObject ask = new JsonObject();
			ask.addProperty("part_number", number);
			ask.addProperty("sha256", Base64.getEncoder().encodeToString(sha256(part)));
			JsonObject signed = asDevice("/media/guest/uploads/" + upload + "/parts", ask);
			Map<String, String> headers = new LinkedHashMap<>();
			JsonElement wanted = signed.get("headers");
			if (wanted != null && wanted.isJsonObject())
			{
				for (Map.Entry<String, JsonElement> header : wanted.getAsJsonObject().entrySet()) { headers.put(header.getKey(), header.getValue().getAsString()); }
			}
			Answer stored = http.send("PUT", text(signed, "url"), headers, part);
			if (stored.status != 200) { throw new IOException("The clip could not be stored (" + stored.status + ")."); }
			progress.at((int) Math.min(99, 100L * Math.min(file.length, at + PART) / file.length));
		}
		completionAsked = false;
		try { asDevice("/media/guest/uploads/" + upload + "/complete", new JsonObject()); }
		catch (IOException e)
		{
			if (!completionAsked || !e.getMessage().contains("upload_not_found")) { throw e; }
		}
		return recording;
	}

	/** Take a guest link's clip down now, with the uploader's key. */
	synchronized void remove(String recordingId, String ownerKey) throws IOException
	{
		JsonObject body = new JsonObject();
		body.addProperty("owner_key", ownerKey);
		Answer answer = http.send("POST", API + "/media/guest/recordings/" + recordingId + "/remove", JSON, bytes(body));
		// Gone already (expired, or removed before) is what was asked for.
		if (answer.status == 404) { return; }
		read(answer);
	}

	/** Whether this game is connected to an Embertide account, until when, and how full the account is. */
	static final class Status
	{
		final boolean connected;
		final long usedBytes;
		final long quotaBytes;
		final long expiresAt;

		Status(boolean connected, long usedBytes, long quotaBytes, long expiresAt)
		{
			this.connected = connected;
			this.usedBytes = usedBytes;
			this.quotaBytes = quotaBytes;
			this.expiresAt = expiresAt;
		}
	}

	/** Ask the service whether this game is connected; links follow the answer. */
	synchronized Status status() throws IOException
	{
		JsonObject answer = asDevice("/media/guest/devices/status", new JsonObject());
		boolean yes = answer.has("connected") && answer.get("connected").getAsBoolean();
		connected = yes;
		long expires = answer.has("expires_at") ? answer.get("expires_at").getAsLong() * 1000 : 0;
		return new Status(yes, yes ? answer.get("used_bytes").getAsLong() : 0, yes ? answer.get("quota_bytes").getAsLong() : 0, expires);
	}

	/** A one-time code for embertide.gg/connect, where the player connects this game to their account. */
	synchronized String connectCode() throws IOException
	{
		String code = text(asDevice("/media/guest/devices/connect", new JsonObject()), "code");
		if (code.isEmpty()) { throw new IOException("The service gave no code."); }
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

	/** A call as this client's device. A device the service no longer knows is asked for again, once. */
	private JsonObject asDevice(String path, JsonObject body) throws IOException
	{
		for (int attempt = 0; ; attempt++)
		{
			if (device == null)
			{
				JsonObject game = new JsonObject();
				game.addProperty("game", "osrs");
				device = text(read(http.send("POST", API + "/media/guest/devices", JSON, bytes(game))), "device_token");
				if (device.isEmpty()) { device = null; throw new IOException("The service gave this client no key."); }
				connected = false;
				if (devices != null) { devices.save(device); }
			}
			Map<String, String> headers = new LinkedHashMap<>(JSON);
			headers.put("x-device-token", device);
			Answer answer = http.send("POST", API + path, headers, bytes(body));
			// Only a device the service no longer knows is replaced; a connected game refused something keeps its device.
			if (answer.status == 403 && attempt == 0 && answer.body.contains("device_not_valid"))
			{
				device = null;
				connected = false;
				if (devices != null) { devices.save(null); }
				continue;
			}
			return read(answer);
		}
	}

	private JsonObject read(Answer answer) throws IOException
	{
		JsonObject body;
		try { body = gson.fromJson(answer.body, JsonObject.class); }
		catch (RuntimeException e) { body = null; }
		if (answer.status != 200 || body == null)
		{
			String code = body == null ? "" : text(body, "error");
			throw new IOException(refusal(code, answer.status));
		}
		return body;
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
				return "Your Embertide account is full. Remove recordings from it, or disconnect to make a link that lasts a week.";
			case "not_a_recording":
				return "This file is not a recording.";
			case "device_already_connected":
				return "This game is already connected to an Embertide account.";
			default:
				return "Embertide did not take the clip (" + (code.isEmpty() ? String.valueOf(status) : code) + ").";
		}
	}

	private byte[] bytes(JsonObject object)
	{
		return gson.toJson(object).getBytes(StandardCharsets.UTF_8);
	}

	private static String clip(String words, int most)
	{
		String value = words == null ? "" : words;
		return value.length() <= most ? value : value.substring(0, most);
	}

	private static String text(JsonObject object, String key)
	{
		JsonElement value = object.get(key);
		return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
	}

	static byte[] sha256(byte[] bytes)
	{
		try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
		catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
	}

	static String hex(byte[] bytes)
	{
		StringBuilder out = new StringBuilder(bytes.length * 2);
		for (byte b : bytes) { out.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16)); }
		return out.toString();
	}
}
