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
 * Uploads one clip to embertide.gg and answers a link that opens it. Nothing is sent until the player asks for a
 * link: this class is only ever called from that press (or from "Make a link for every clip", which the player
 * turns on). What is sent is the clip's file as it is on disk, its title and its file name; no account is needed.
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
	/** This client's device, asked for once and kept until the client closes or the service refuses it. */
	private String device;

	ClipShare(Http http, Gson gson)
	{
		this.sender = http;
		this.gson = gson;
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

	/** A link and when it stops working, in milliseconds since 1970. */
	static final class Link
	{
		final String url;
		final long expiresAt;

		Link(String url, long expiresAt)
		{
			this.url = url;
			this.expiresAt = expiresAt;
		}
	}

	/** Told how far an upload is, 0 to 100, after each part. */
	interface Progress
	{
		void at(int percent);
	}

	/** Upload the clip and answer its link. Blocks; call it off the client thread. */
	synchronized String share(byte[] file, String title, String fileName) throws IOException
	{
		return share(file, title, fileName, SITE);
	}

	/** The same, with the link on another site that serves the same recordings: a test address. */
	synchronized String share(byte[] file, String title, String fileName, String site) throws IOException
	{
		return upload(file, title, fileName, site, percent -> { }).url;
	}

	/** Upload the clip, telling `progress` as each part lands, and answer its link and when it expires. */
	synchronized Link upload(byte[] file, String title, String fileName, String site, Progress progress) throws IOException
	{
		if (file.length == 0) { throw new IOException("The clip is empty."); }
		long started = System.currentTimeMillis();
		byte[] token = new byte[32];
		random.nextBytes(token);
		String preview = Base64.getUrlEncoder().withoutPadding().encodeToString(token);

		JsonObject card = new JsonObject();
		card.addProperty("title", clip(title, 200));
		card.addProperty("game", "osrs");
		card.addProperty("source", "runelite-clip");
		card.addProperty("filename", clip(fileName, 255));
		JsonObject target = new JsonObject();
		// A fresh id each time: a second link for the same clip is a second upload, never the first one without its key.
		byte[] id = new byte[16];
		random.nextBytes(id);
		target.addProperty("client_id", "clip-" + hex(id));
		target.add("card", card);
		target.addProperty("preview_token_hash", hex(sha256(preview.getBytes(StandardCharsets.UTF_8))));
		JsonObject begin = new JsonObject();
		begin.addProperty("kind", "archive");
		begin.addProperty("bytes", file.length);
		begin.addProperty("content_sha256", hex(sha256(file)));
		begin.add("target", target);

		JsonObject begun = asDevice("/media/guest/uploads", begin);
		String recording = text(begun, "recording_id");
		// The same file sent before is already there, under the link it got then; this link's key would not open it.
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
		progress.at(100);
		return new Link(site(site) + "/replay/" + recording + "#claim=" + preview, started + LINK_MILLIS);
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
			}
			Map<String, String> headers = new LinkedHashMap<>(JSON);
			headers.put("x-device-token", device);
			Answer answer = http.send("POST", API + path, headers, bytes(body));
			if (answer.status == 403 && attempt == 0) { device = null; continue; }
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
			default:
				return "Embertide did not take the clip (" + (code.isEmpty() ? String.valueOf(status) : code) + ").";
		}
	}

	/** The site a link is on: an https address with nothing after its host, or embertide.gg. */
	static String site(String wanted)
	{
		String value = wanted == null ? "" : wanted.trim();
		while (value.endsWith("/")) { value = value.substring(0, value.length() - 1); }
		return value.matches("https://[a-z0-9.-]+") ? value : SITE;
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
