package gg.embertide.runelite;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.junit.Test;

public class ClipShareTest
{
	private static final String API = ClipShare.API + "/media/guest/";
	private static final String STORAGE = "https://embertide-media.s3.us-east-1.amazonaws.com/part?X-Amz-Signature=a%2Fb";
	private final Gson gson = new Gson();
	private static final String TEXT = "{\"type\":\"mccr.header\"}\n{\"type\":\"capture.end\"}\n";
	private final byte[] file = zipped(TEXT);
	private final List<JsonObject> uploads = new ArrayList<>();
	private final ClipShare share = new ClipShare(this::respond, gson);
	private int completions;

	/** A clip file as the recorder writes one: gzipped lines. */
	private static byte[] zipped(String text)
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream zip = new GZIPOutputStream(out)) { zip.write(text.getBytes(UTF_8)); }
		catch (IOException e) { throw new AssertionError(e); }
		return out.toByteArray();
	}

	private ClipShare.Answer respond(String method, String url, Map<String, String> headers, byte[] data) throws IOException
	{
		if (method.equals("PUT"))
		{
			assertEquals(STORAGE, url);
			assertEquals(Map.of("signed", "value"), headers);
			assertArrayEquals(file, data);
			return new ClipShare.Answer(200, null);
		}
		assertEquals("POST", method);
		assertEquals("application/json", headers.get("content-type"));
		JsonObject request = gson.fromJson(new String(data, UTF_8), JsonObject.class);
		if (url.equals(API + "devices"))
		{
			assertEquals("osrs", request.get("game").getAsString());
			assertFalse(headers.containsKey("x-device-token"));
			return new ClipShare.Answer(200, "{\"device_token\":\"device\"}");
		}
		assertEquals("device", headers.get("x-device-token"));
		switch (url)
		{
			case API + "devices/status":
				assertTrue(request.entrySet().isEmpty());
				return new ClipShare.Answer(200, "{\"connected\":true,\"expires_at\":9,\"used_bytes\":12,\"quota_bytes\":8000000000}");
			case API + "uploads":
				assertEquals(Set.of("kind", "bytes", "target", "content_sha256"), request.keySet());
				uploads.add(request);
				return new ClipShare.Answer(200, "{\"status\":\"uploading\",\"recording_id\":\"r\",\"upload_id\":\"u\"}");
			case API + "uploads/u/parts":
				assertEquals(1, request.get("part_number").getAsInt());
				assertEquals(Base64.getEncoder().encodeToString(ClipShare.sha256(file)), request.get("sha256").getAsString());
				return new ClipShare.Answer(200, "{\"url\":\"" + STORAGE + "\",\"headers\":{\"signed\":\"value\"}}");
			case API + "uploads/u/complete":
				assertTrue(request.entrySet().isEmpty());
				completions++;
				return new ClipShare.Answer(200, "{\"status\":\"ready\"}");
			case API + "shares":
				assertEquals(uploads.get(0).get("target"), request);
				return new ClipShare.Answer(200, "{\"recording_id\":\"r\",\"generation\":\"g\",\"token\":\"share\",\"expires_at\":85}");
			default:
				throw new AssertionError("Unexpected request");
		}
	}

	@Test
	public void guestUploadSendsOnlyHashesOfTheTwoLinkKeys() throws IOException
	{
		List<Integer> progress = new ArrayList<>();
		long before = System.currentTimeMillis();
		ClipShare.Link link = share.upload(file, "My clip", "clip.gz", 17.625, progress::add);
		long started = link.expiresAt - java.time.Duration.ofDays(7).toMillis();
		assertTrue(started >= before && started <= System.currentTimeMillis());
		assertEquals(List.of(0, 99, 100), progress);
		assertEquals(1, completions);
		JsonObject begin = uploads.get(0);
		assertEquals("archive", begin.get("kind").getAsString());
		assertEquals(file.length, begin.get("bytes").getAsInt());
		// The clip's text, not its zipped bytes: every computer that downloads it checks the text it unpacked.
		assertEquals(ClipShare.hex(ClipShare.sha256(TEXT.getBytes(UTF_8))), begin.get("content_sha256").getAsString());
		JsonObject target = begin.getAsJsonObject("target");
		assertEquals(Set.of("client_id", "card", "owner_key_hash", "preview_token_hash"), target.keySet());
		assertTrue(target.get("client_id").getAsString().startsWith("clip-"));
		assertEquals(gson.fromJson("{\"game\":\"osrs\",\"source\":\"runelite-clip\",\"title\":\"My clip\",\"filename\":\"clip.gz\",\"duration_seconds\":17.625}",
			JsonObject.class), target.get("card"));
		String prefix = ClipShare.SITE + "/replay/r#claim=";
		assertTrue(link.url.startsWith(prefix));
		assertFalse(link.url.contains(link.ownerKey));
		assertEquals(ClipShare.hex(ClipShare.sha256(link.url.substring(prefix.length()).getBytes(UTF_8))), target.get("preview_token_hash").getAsString());
		assertEquals(ClipShare.hex(ClipShare.sha256(link.ownerKey.getBytes(UTF_8))), target.get("owner_key_hash").getAsString());
	}

	@Test
	public void connectedUploadSharesTheArchiveAndItsCopy() throws IOException
	{
		ClipShare.Status status = share.status();
		assertTrue(status.connected);
		assertEquals(9000, status.expiresAt);
		assertEquals(12, status.usedBytes);
		assertEquals(8000000000L, status.quotaBytes);
		ClipShare.Link link = share.upload(file, "Boss", "clip.gz", 10.75, percent -> {});
		assertEquals(2, completions);
		assertEquals(ClipShare.hex(ClipShare.sha256(TEXT.getBytes(UTF_8))), uploads.get(0).get("content_sha256").getAsString());
		assertEquals(Set.of("client_id", "card"), uploads.get(0).getAsJsonObject("target").keySet());
		JsonObject card = uploads.get(0).getAsJsonObject("target").getAsJsonObject("card");
		assertEquals(10.75, card.get("duration_seconds").getAsDouble(), 0.0);
		JsonObject copy = uploads.get(1);
		assertEquals("share_copy", copy.get("kind").getAsString());
		assertEquals(JsonNull.INSTANCE, copy.get("content_sha256"));
		assertEquals(gson.fromJson("{\"recording_id\":\"r\",\"generation\":\"g\"}", JsonObject.class), copy.get("target"));
		assertEquals(ClipShare.SITE + "/watch/?share=share", link.url);
		assertEquals(85000, link.expiresAt);
		assertNull(link.ownerKey);
	}

	@Test
	public void unknownLengthsStayOffTheCard() throws IOException
	{
		for (double seconds : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY})
		{
			share.upload(file, "Boss", "clip.gz", seconds, percent -> {});
			JsonObject target = uploads.get(uploads.size() - 1).getAsJsonObject("target");
			assertFalse(target.getAsJsonObject("card").has("duration_seconds"));
		}
	}

	@Test
	public void partyGrantUsesTheGuestPreviewOnly() throws IOException
	{
		ClipShare.Guest guest = share.party(file);
		JsonObject target = uploads.get(0).getAsJsonObject("target");
		assertFalse(target.getAsJsonObject("card").has("duration_seconds"));
		assertEquals("party.e4d", target.getAsJsonObject("card").get("filename").getAsString());
		assertEquals("Party replay", target.getAsJsonObject("card").get("title").getAsString());
		assertEquals(ClipShare.hex(ClipShare.sha256(guest.preview.getBytes(UTF_8))), target.get("preview_token_hash").getAsString());
		ClipShare host = new ClipShare((method, url, headers, body) ->
		{
			assertEquals("POST", method);
			assertEquals(API + "read", url);
			assertFalse(headers.containsKey("x-device-token"));
			JsonObject request = gson.fromJson(new String(body, UTF_8), JsonObject.class);
			assertEquals(Set.of("recording_id", "part", "preview_token"), request.keySet());
			assertEquals("r", request.get("recording_id").getAsString());
			assertEquals("archive", request.get("part").getAsString());
			assertTrue(guest.preview.equals(request.get("preview_token").getAsString()));
			return new ClipShare.Answer(200, "{\"recording_id\":\"r\",\"part\":\"archive\",\"expires_in\":60,\"url\":\"" + STORAGE + "\"}");
		}, gson);
		assertEquals(STORAGE, host.partyRead(guest));
		share.status();
		assertThrows(IOException.class, () -> share.party(file));
		assertEquals(1, uploads.size());
	}

	@Test
	public void partyGrantMustMatchTheRequestedArchiveAndHaveAShortExpiry()
	{
		ClipShare.Guest guest = new ClipShare.Guest("r", "preview", "owner");
		for (String fields : List.of(
			"\"recording_id\":\"other\",\"part\":\"archive\",\"expires_in\":60",
			"\"recording_id\":\"r\",\"part\":\"other\",\"expires_in\":60",
			"\"recording_id\":\"r\",\"part\":\"archive\",\"expires_in\":61",
			"\"recording_id\":\"r\",\"part\":\"archive\",\"expires_in\":0",
			"\"recording_id\":\"r\",\"part\":\"archive\",\"expires_in\":-1",
			"\"recording_id\":\"r\",\"part\":\"archive\""))
		{
			ClipShare client = new ClipShare((method, url, headers, body) ->
				new ClipShare.Answer(200, "{\"url\":\"" + STORAGE + "\"," + fields + "}"), gson);
			assertThrows(IOException.class, () -> client.partyRead(guest));
		}
	}

	@Test
	public void expiredDeviceIsReplacedBeforeRetryingTheSameRequest() throws IOException
	{
		List<String> devices = new ArrayList<>();
		ClipShare client = new ClipShare((method, url, headers, body) ->
		{
			if (url.equals(API + "devices"))
			{
				return new ClipShare.Answer(200, "{\"device_token\":\"device" + devices.size() + "\"}");
			}
			assertEquals(API + "devices/connect", url);
			devices.add(headers.get("x-device-token"));
			return devices.size() == 1 ? new ClipShare.Answer(403, "{\"error\":\"device_not_valid\"}")
				: new ClipShare.Answer(200, "{\"code\":\"example\"}");
		}, gson);
		assertEquals("example", client.connectCode());
		assertEquals(List.of("device0", "device1"), devices);
	}

	@Test
	public void missingUploadMeansSuccessOnlyAfterALostCompletionResponse() throws IOException
	{
		ClipShare client = new ClipShare((method, url, headers, body) ->
		{
			if (!url.equals(API + "uploads/u/complete")) { return respond(method, url, headers, body); }
			if (++completions == 1) { throw new IOException("Connection lost"); }
			return new ClipShare.Answer(404, "{\"error\":\"upload_not_found\"}");
		}, gson);
		assertTrue(client.share(file, "Boss", "clip.gz").startsWith(ClipShare.SITE + "/replay/r#claim="));
		assertEquals(2, completions);
		assertThrows(IOException.class, () -> client.share(file, "Boss", "clip.gz"));
		assertEquals(3, completions);
	}

	@Test
	public void clipsGoOnlyToEmbertidesOwnStorage() throws IOException
	{
		for (String host : ClipShare.STORAGE_HOSTS)
		{
			String url = "https://" + host + "/embertide-studio/rec/a/b.mccr.gz?partNumber=1&X-Amz-Signature=a%2Fb%3D";
			assertEquals(url, ClipShare.storage(url));
		}
		String host = "embertide-media.s3.us-east-1.amazonaws.com";
		for (String url : List.of("http://" + host + "/part", "https://" + host + ":8443/part", "https://user@" + host + "/part",
			"https://" + host + "@example.com/part", "https://" + host + ".example.com/part", "https://other-" + host + "/part",
			"https://s3.us-east-1.amazonaws.com/embertide-media/part", "https://other.s3.us-east-1.amazonaws.com/part",
			"https://example.com/" + host, "https://127.0.0.1/part", "ftp://" + host + "/part", "part"))
		{
			ClipShare client = new ClipShare((method, to, headers, body) ->
			{
				assertEquals(url, "POST", method);
				return to.equals(API + "uploads/u/parts") ? new ClipShare.Answer(200, "{\"url\":\"" + url + "\"}")
					: respond(method, to, headers, body);
			}, gson);
			IOException error = assertThrows(url, IOException.class, () -> client.share(file, "Boss", "clip.gz"));
			assertEquals("The service gave an upload address that is not Embertide's.", error.getMessage());
		}
		assertEquals(0, completions);
	}

	@Test
	public void refusalsAndIncompleteResponsesNeverStartAStorageRequest()
	{
		for (ClipShare.Answer answer : List.of(new ClipShare.Answer(200, "{\"upload_id\":\"u\"}"),
			new ClipShare.Answer(200, "[]"), new ClipShare.Answer(400, "{\"error\":\"file_too_large\"}")))
		{
			ClipShare client = new ClipShare((method, url, headers, body) ->
			{
				if (url.equals(API + "devices")) { return respond(method, url, headers, body); }
				assertEquals(API + "uploads", url);
				return answer;
			}, gson);
			IOException error = assertThrows(IOException.class, () -> client.share(file, "Boss", "clip.gz"));
			if (answer.status == 400) { assertEquals("This clip is too big to share.", error.getMessage()); }
		}
	}

	@Test
	public void removingTheInterfaceKeepsSceneRowsAndUnrecognizedLines() throws IOException
	{
		String scene = "{\"type\":\"position\",\"payload\":{\"type\":\"osrs.click\"}}\n"
			+ "{\"type\":\"chat.message\"}\n{\"type\":\"osrs.prayers\"}\ninvalid\n";
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream zip = new GZIPOutputStream(out))
		{
			zip.write(scene.getBytes(UTF_8));
			for (String type : List.of("inventory", "equipment", "spellbook", "interface", "widgets", "chatbox", "click"))
			{
				zip.write(("{\"type\":\"osrs." + type + "\"}\n").getBytes(UTF_8));
			}
		}
		assertTrue(ClipShare.holdsScreen(new ByteArrayInputStream(out.toByteArray()), gson));
		byte[] filtered = ClipShare.withoutScreen(out.toByteArray(), gson);
		assertFalse(ClipShare.holdsScreen(new ByteArrayInputStream(filtered), gson));
		try (GZIPInputStream zip = new GZIPInputStream(new ByteArrayInputStream(filtered)))
		{
			assertEquals(scene, new String(zip.readAllBytes(), UTF_8));
		}
	}
}
