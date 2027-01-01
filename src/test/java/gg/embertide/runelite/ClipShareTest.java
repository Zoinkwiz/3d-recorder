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
import java.awt.image.BufferedImage;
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
import javax.imageio.ImageIO;
import org.junit.Test;

public class ClipShareTest
{
	private static final String API = ClipShare.API + "/media/guest/";
	private static final String STORAGE = "https://embertide-media.s3.us-east-1.amazonaws.com/part?X-Amz-Signature=a%2Fb";
	private final Gson gson = new Gson();
	private static final String TEXT = "{\"type\":\"mccr.header\"}\n{\"type\":\"capture.end\"}\n";
	private byte[] file = zipped(TEXT);
	private static final String VOICE = "{\"type\":\"osrs.microphone\",\"payload\":{\"start_s\":0.2,\"pcm16le\":\"AQACAA==\"}}\n";
	private static final String HEADER = "{\"type\":\"mccr.header\",\"game\":\"osrs\"}\n";
	private static final String END = "{\"type\":\"mccr.capture_end\",\"elapsed_s\":2}\n";
	private static final String POSTER = "k1." + "aB-_".repeat(4) + "." + "x9_-".repeat(32);
	private static final String GUEST_ID = "00000000-0000-4000-8000-000000000001";
	private final List<JsonObject> uploads = new ArrayList<>();
	private final ClipShare share = new ClipShare(this::respond, gson);

	private static String share(ClipShare client, byte[] file, String title, String name) throws IOException
	{
		return client.upload(file, title, name, 0, true, null, percent -> {}).url;
	}
	private int completions;
	private boolean paired;
	private int checks;
	private static final String RECORDING = "11111111-2222-4333-8444-555555555555";
	private static final String VIEWER = "v".repeat(43);
	private static final String PREVIEW = ClipShare.SITE + "/replay/" + RECORDING + "#claim=" + VIEWER;
	private static final String WATCH = ClipShare.SITE + "/watch/?share=" + VIEWER;

	/** A clip file as the recorder writes one: gzipped lines. */
	private static byte[] zipped(String text)
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream zip = new GZIPOutputStream(out)) { zip.write(text.getBytes(UTF_8)); }
		catch (IOException e) { throw new AssertionError(e); }
		return out.toByteArray();
	}

	@Test
	public void dinkMarksOnlyTheFilteredCopyAndKeepsTheGzipAndThumbnailIntact() throws IOException
	{
		for(byte[] thumbnail : List.of(new byte[0],new byte[]{1,2,3})){
			byte[] copy=ClipShare.forUpload(file,gson,false,thumbnail);
			byte[] expected=copy.clone();
			assertEquals(0,java.nio.ByteBuffer.wrap(copy).getInt(4));
			ClipShare.markDink(copy);
			assertEquals("DINK",new String(copy,4,4,UTF_8));
			try (var in=new GZIPInputStream(new ByteArrayInputStream(copy))){
				assertEquals(TEXT,new String(in.readAllBytes(),UTF_8));
			}
			java.nio.ByteBuffer.wrap(copy).putInt(4,0);
			assertArrayEquals(expected,copy);
			assertArrayEquals(zipped(TEXT),file);
		}
	}

	/** Independent gzip extra-field fixture. The JPEG never becomes a recording row. */
	private static byte[] framed(String text, byte[] jpeg) throws IOException
	{
		byte[] gzip = zipped(text);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		gzip[3] = 4;
		out.write(gzip, 0, 10);
		out.write(jpeg.length + 4);
		out.write((jpeg.length + 4) >> 8);
		out.write('E');
		out.write('T');
		out.write(jpeg.length);
		out.write(jpeg.length >> 8);
		out.write(jpeg);
		out.write(gzip, 10, gzip.length - 10);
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
				checks++;
				if (!paired) { return new ClipShare.Answer(200, "{\"connected\":false,\"expires_at\":9}"); }
				return new ClipShare.Answer(200, "{\"connected\":true,\"expires_at\":9,\"used_bytes\":12,\"quota_bytes\":8000000000}");
			case API + "uploads":
				assertEquals(Set.of("kind", "bytes", "target", "content_sha256"), request.keySet());
				uploads.add(request);
				return new ClipShare.Answer(200, "{\"status\":\"uploading\",\"recording_id\":\"" + GUEST_ID + "\",\"upload_id\":\"u\"}");
			case API + "uploads/u/parts":
				assertEquals(1, request.get("part_number").getAsInt());
				assertEquals(Base64.getEncoder().encodeToString(ClipShare.sha256(file)), request.get("sha256").getAsString());
				return new ClipShare.Answer(200, "{\"url\":\"" + STORAGE + "\",\"headers\":{\"signed\":\"value\"}}");
			case API + "uploads/u/complete":
				assertTrue(request.entrySet().isEmpty());
				completions++;
				return new ClipShare.Answer(200, "{\"status\":\"ready\"}");
			case API + "shares":
				assertFalse(request.has("voice_included"));
				assertEquals(uploads.get(0).get("target"), request);
				return new ClipShare.Answer(200, "{\"recording_id\":\"" + GUEST_ID + "\",\"generation\":\"g\",\"token\":\"" + VIEWER + "\",\"expires_at\":85,\"voice_included\":false}");
			default:
				throw new AssertionError("Unexpected request");
		}
	}

	@Test
	public void uploadingRawClipsExpandsMotionAndKeepsTimesAndConsent() throws IOException
	{
		var session = new MccrSession("osrs:surface", 30);
		var encoder = new RowEncoder(gson, true);
		var out = new ByteArrayOutputStream();
		var first = session.record(RowTypes.MOTION, 0, gson.fromJson("{'samples':" + BinaryMotionTest.FIRST + "}", JsonObject.class), "player");
		var screen = session.record("osrs.chatbox", 0, new JsonObject(), "player");
		var voice = session.record(RowTypes.MICROPHONE, 0, new JsonObject(), "player");
		var second = session.record(RowTypes.MOTION, 1, gson.fromJson("{'samples':" + BinaryMotionTest.SECOND + "}", JsonObject.class), "player");
		try (var zip = new GZIPOutputStream(out))
		{
			var header = gson.fromJson("{'type':'mccr.header','osrs':{},'source':{'account':'private-id'}}", JsonObject.class);
			for (var row : List.of(header, first, screen, voice, second))
			{
				zip.write(encoder.encode(row));
				encoder.kept();
			}
		}
		byte[] original = out.toByteArray();
		var parts = ClipShare.contents(new ByteArrayInputStream(original), gson);
		assertTrue(parts.screen && parts.microphone);
		byte[] filtered = ClipShare.forUpload(original, gson, false, null);
		var none = ClipShare.contents(new ByteArrayInputStream(filtered), gson);
		assertFalse(none.screen || none.microphone);
		for (boolean includeScreen : new boolean[]{true, false})
		{
			byte[] copy = ClipShare.forUpload(original, gson, includeScreen, null);
			var one = ClipShare.contents(new ByteArrayInputStream(copy), gson);
			try (var zip = new GZIPInputStream(new ByteArrayInputStream(copy)))
			{
				assertFalse(new String(zip.readAllBytes(), UTF_8).contains("private-id"));
			}
			assertEquals(includeScreen, one.screen);
			assertFalse(one.microphone);
		}
		try (var zip = new GZIPInputStream(new ByteArrayInputStream(filtered)))
		{
			var lines = new String(zip.readAllBytes(), UTF_8).lines().toArray(String[]::new);
			assertEquals(3, lines.length);
			assertEquals("mccr.header", gson.fromJson(lines[0], JsonObject.class).get("type").getAsString());
			assertEquals(gson.fromJson(gson.toJson(first), JsonObject.class), gson.fromJson(lines[1], JsonObject.class));
			assertEquals(gson.fromJson(gson.toJson(second), JsonObject.class), gson.fromJson(lines[2], JsonObject.class));
		}
	}

	@Test
	public void guestAndConnectedUploadsStripLocalAccountBeforeHashing() throws IOException
	{
		String header = "{\"type\":\"mccr.header\",\"source\":{\"account\":\"local-only\"},\"game\":\"osrs\"}\n";
		String hit = "{\"type\":\"osrs.hit\",\"payload\":{\"source\":\"player\"}}\n";
		String screen = "{\"type\":\"osrs.click\"}\n";
		byte[] original = zipped(header + hit + screen + END);
		byte[] jpeg = {1, 2, 3};
		for (boolean connected : new boolean[]{false, true})
		{
			paired = connected;
			for (boolean includeScreen : new boolean[]{false, true})
			{
				uploads.clear();
				String expected = HEADER + hit + (includeScreen ? screen : "") + END;
				file = framed(expected, jpeg);
				// The transport also checks each PUT and its part checksum.
				share.upload(original, "Boss", "clip.e4d", 2, includeScreen, jpeg, percent -> {});
				assertEquals(connected ? 2 : 1, uploads.size());
				assertEquals(ClipShare.contentHash(zipped(expected)), uploads.get(0).get("content_sha256").getAsString());
				if (connected) assertEquals(JsonNull.INSTANCE, uploads.get(1).get("content_sha256"));
			}
		}
		assertEquals(6, completions);
		assertArrayEquals(zipped(header + hit + screen + END), original);
	}

	@Test
	public void unreadableOrRepeatedHeadersStopBeforeAnyNetworkRequest()
	{
		String broken = "{\"type\":\"mccr.header\",\"source\":{\"account\":\"local-only\"}\n";
		for (String rows : List.of("", END, broken + END, HEADER + HEADER + END, HEADER + broken + END))
		{
			ClipShare client = new ClipShare((method, url, headers, body) -> {
				throw new AssertionError("Unexpected network request");
			}, gson);
			assertThrows(IOException.class, () -> share(client, zipped(rows), "Boss", "clip.e4d"));
		}
	}

	@Test
	public void guestUploadSendsOnlyHashesOfTheTwoLinkKeys() throws IOException
	{
		List<Integer> progress = new ArrayList<>();
		long before = System.currentTimeMillis();
		ClipShare.Link link = share.upload(file, "My clip", "clip.gz", 17.625, true, null, progress::add);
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
		String prefix = ClipShare.SITE + "/r/gAAAAAAAAQACAAAAAAAAAAQ";
		assertTrue(link.url.startsWith(prefix));
		assertFalse(link.url.contains(link.ownerKey));
		assertEquals(ClipShare.hex(ClipShare.sha256(link.url.substring(prefix.length()).getBytes(UTF_8))), target.get("preview_token_hash").getAsString());
		assertEquals(ClipShare.hex(ClipShare.sha256(link.ownerKey.getBytes(UTF_8))), target.get("owner_key_hash").getAsString());
	}

	@Test
	public void connectedUploadSharesTheArchiveAndItsCopy() throws IOException
	{
		paired = true;
		ClipShare.Status status = share.status();
		assertTrue(status.connected);
		assertEquals(9000, status.expiresAt);
		assertEquals(12, status.usedBytes);
		assertEquals(8000000000L, status.quotaBytes);
		ClipShare.Link link = share.upload(file, "Boss", "clip.gz", 10.75, true, null, percent -> {});
		assertEquals(2, completions);
		assertEquals(ClipShare.hex(ClipShare.sha256(TEXT.getBytes(UTF_8))), uploads.get(0).get("content_sha256").getAsString());
		assertEquals(Set.of("client_id", "card"), uploads.get(0).getAsJsonObject("target").keySet());
		JsonObject card = uploads.get(0).getAsJsonObject("target").getAsJsonObject("card");
		assertEquals(10.75, card.get("duration_seconds").getAsDouble(), 0.0);
		JsonObject copy = uploads.get(1);
		assertEquals("share_copy", copy.get("kind").getAsString());
		assertEquals(JsonNull.INSTANCE, copy.get("content_sha256"));
		assertEquals(gson.fromJson("{\"recording_id\":\"" + GUEST_ID + "\",\"generation\":\"g\"}", JsonObject.class), copy.get("target"));
		assertEquals(ClipShare.SITE + "/r/s" + VIEWER, link.url);
		assertEquals(85000, link.expiresAt);
		assertNull(link.ownerKey);
	}

	@Test
	public void onlyTheFreshSceneAppearsInGuestAndConnectedUploads() throws IOException
	{
		ByteArrayOutputStream image = new ByteArrayOutputStream();
		assertTrue(ImageIO.write(new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB), "jpeg", image));
		byte[] jpeg = image.toByteArray();
		String screen = "{\"type\":\"osrs.chatbox\"}\n";
		String original = HEADER + screen + VOICE + END;
		byte[] local = framed(original, new byte[]{1, 2, 3});
		ClipShare guest = new ClipShare(this::respond, gson);
		// The fake compares the exact compressed bytes and part checksums on the wire.
		file = framed(HEADER + END, jpeg);
		ClipShare.Link link = guest.upload(local, "Boss", "clip.e4d", 2, false, jpeg, percent -> {});
		assertTrue(link.url.startsWith(ClipShare.SITE + "/r/pAAAAAAAAQACAAAAAAAAAAQ"));
		var preview = ReplayLink.read(link.url);
		assertEquals(GUEST_ID, preview.id);
		assertEquals(43, preview.token.length());
		assertFalse(link.url.contains(link.ownerKey));
		assertEquals(ClipShare.contentHash(zipped(HEADER + END)), uploads.get(0).get("content_sha256").getAsString());
		assertEquals(ClipShare.hex(ClipShare.sha256(preview.token.getBytes(UTF_8))),
			uploads.get(0).getAsJsonObject("target").get("preview_token_hash").getAsString());

		uploads.clear();
		paired = true;
		file = framed(HEADER + END, jpeg);
		ClipShare.Link watch = share.upload(local, "Boss", "clip.e4d", 2, false, jpeg, percent -> {});
		assertEquals(3, completions);
		assertEquals(85000, watch.expiresAt);
		assertEquals(ClipShare.SITE + "/r/s" + VIEWER, watch.url);
		assertEquals(ClipShare.contentHash(zipped(HEADER + END)), uploads.get(0).get("content_sha256").getAsString());
		assertArrayEquals(framed(original, new byte[]{1, 2, 3}), local);
	}

	@Test
	public void onlyAnOptedInDinkUploadHasTheMarkerOnTheWire() throws IOException
	{
		byte[] original=zipped(HEADER + END);
		for(boolean connected : List.of(false,true)){
			paired=connected;
			for(boolean dink : List.of(false,true)){
				for(byte[] thumbnail : new byte[][]{null,new byte[0],new byte[]{1,2,3}}){
					uploads.clear();
					file=ClipShare.forUpload(original,gson,true,thumbnail);
					if(dink && thumbnail!=null){
						file[4]='D';
						file[5]='I';
						file[6]='N';
						file[7]='K';
					}
					share.upload(original,"Boss","clip.e4d",2,true,thumbnail,percent -> {},dink);
					assertEquals(connected ? 2 : 1,uploads.size());
					assertEquals(ClipShare.contentHash(original),uploads.get(0).get("content_sha256").getAsString());
					assertArrayEquals(zipped(HEADER + END),original);
				}
			}
		}
	}

	@Test
	public void noFreshFrameMeansNoStaleImageAndNoPosterRequest() throws IOException
	{
		byte[] local = framed(HEADER + END, new byte[]{1, 2, 3});
		file = zipped(HEADER + END);
		file = ClipShare.forUpload(local, new Gson(), true, new byte[0]);
		assertArrayEquals(new byte[]{4, 0, 'E', 'V', 0, 0}, java.util.Arrays.copyOfRange(file, 10, 16));
		var video = share.upload(local, "Boss", "clip.e4d", 2, true, new byte[0], percent -> {});
		assertTrue(video.url.startsWith(ClipShare.SITE + "/r/p"));
		file = zipped(HEADER + END);
		for (byte[] image : new byte[][]{null, new byte[56 * 1024 - 15]})
		{
			ClipShare.Link link = share.upload(local, "Boss", "clip.e4d", 2, true, image, percent -> {});
			assertTrue(link.url.startsWith(ClipShare.SITE + "/r/gAAAAAAAAQACAAAAAAAAAAQ"));
		}
		assertEquals(3, completions);
	}

	@Test
	public void browserPairingAndDisconnectionOverrideTheLastKnownState() throws IOException
	{
		assertFalse(share.status().connected);
		paired = true;
		assertEquals(ClipShare.SITE + "/r/s" + VIEWER, share(share, file, "Boss", "clip.gz"));
		paired = false;
		assertTrue(share(share, file, "Boss", "next.gz").startsWith(ClipShare.SITE + "/r/gAAAAAAAAQACAAAAAAAAAAQ"));
		assertEquals(3, checks);
		assertEquals(3, completions);
	}

	@Test
	public void compactGuestLinkKeepsTheSaveKeyOffTheViewingPage() {
		String link = ReplayLink.guest(RECORDING, VIEWER, false);
		assertEquals(PREVIEW + "&key=private", ReplayLink.savePage(link, "private"));
		assertEquals(link, ReplayLink.savePage(link, null));
		assertNull(ReplayLink.read(link + "#key=private"));
		assertEquals(WATCH, ReplayLink.savePage(WATCH, "private"));
		assertEquals("https://example.org", ReplayLink.savePage("https://example.org", "private"));
		assertNull(ReplayLink.read(link + "?share=second"));
		assertNull(ReplayLink.read(ClipShare.SITE + "/r/g" + "x".repeat(65)));
		assertNull(ReplayLink.read(ClipShare.SITE + "/r/s" + "x".repeat(31)));
	}

	@Test
	public void unknownConnectionNeverUploadsAsGuest() throws IOException
	{
		for (String result : List.of("{}", "{\"connected\":null}", "{\"connected\":\"false\"}", "{\"connected\":true}"))
		{
			ClipShare client = new ClipShare((method, url, headers, body) ->
			{
				if (url.equals(API + "devices/status")) { return new ClipShare.Answer(200, result); }
				return respond(method, url, headers, body);
			}, gson);
			assertThrows(IOException.class, () -> share(client, file, "Boss", "clip.gz"));
		}
		assertTrue(uploads.isEmpty());
	}

	@Test
	public void retriesOnlyTheRefusedArchiveAfterPairingAndOnlyOnce() throws IOException
	{
		ClipShare client = new ClipShare((method, url, headers, body) ->
		{
			if (url.equals(API + "uploads") && !paired)
			{
				paired = true;
				return new ClipShare.Answer(409, "{\"error\":\"device_already_connected\"}");
			}
			if (url.equals(API + "shares"))
			{
				return new ClipShare.Answer(200, "{\"recording_id\":\"" + GUEST_ID + "\",\"generation\":\"g\",\"token\":\"" + VIEWER + "\",\"expires_at\":253402214400}");
			}
			return respond(method, url, headers, body);
		}, gson);
		ClipShare.Link link = client.upload(file, "Boss", "clip.gz", 12, true, null, ignored -> {});
		assertEquals(ClipShare.SITE + "/r/s" + VIEWER, link.url);
		assertEquals(ClipShare.PERMANENT, link.expiresAt);
		assertEquals(2, checks);
		assertEquals(2, completions);

		ClipShare refused = new ClipShare((method, url, headers, body) ->
		{
			if (url.equals(API + "uploads")) { return new ClipShare.Answer(403, "{\"error\":\"device_not_connected\"}"); }
			return respond(method, url, headers, body);
		}, gson);
		assertThrows(IOException.class, () -> share(refused, file, "Boss", "clip.gz"));
		assertEquals(4, checks);
		assertEquals(2, completions);
	}

	@Test
	public void aRefusalAfterUploadingNeverRestartsTheUpload()
	{
		paired = true;
		ClipShare client = new ClipShare((method, url, headers, body) ->
		{
			if (url.equals(API + "uploads") && completions == 1) { return new ClipShare.Answer(403, "{\"error\":\"device_not_connected\"}"); }
			return respond(method, url, headers, body);
		}, gson);
		assertThrows(IOException.class, () -> share(client, file, "Boss", "clip.gz"));
		assertEquals(1, checks);
		assertEquals(1, completions);
	}

	private ClipLinks.Kept kept(String url)
	{
		return new ClipLinks.Kept("test", "Boss", 12, url, 10, RECORDING, url.equals(PREVIEW) ? "private" : null);
	}

	@Test
	public void guestCheckPreservesTheViewerUrlAfterClaimAndDropsGuestActions() throws IOException
	{
		ClipShare client = new ClipShare((method, url, headers, body) ->
		{
			assertEquals("POST", method);
			assertEquals(API + "read", url);
			assertEquals(Map.of("content-type", "application/json"), headers);
			assertEquals(Map.of("recording_id", RECORDING, "part", "archive", "preview_token", VIEWER),
				gson.fromJson(new String(body, UTF_8), Map.class));
			String grant = "{\"recording_id\":\"" + RECORDING + "\",\"part\":\"archive\",\"expires_in\":60,\"url\":\"signed\"";
			return new ClipShare.Answer(200, grant + (paired ? ",\"claimed\":true,\"expires_at\":253402214400}" : "}"));
		}, gson);
		ClipLinks.Kept guest = kept(PREVIEW);
		assertEquals(guest, client.checkLink(guest));
		for (boolean withImage : new boolean[] {false, true}) {
			var compact = kept(ReplayLink.guest(RECORDING, VIEWER, withImage));
			assertEquals(compact, client.checkLink(compact));
			assertNull(client.checkLink(kept(ReplayLink.guest(GUEST_ID, VIEWER, withImage))));
		}
		paired = true;
		ClipLinks.Kept saved = client.checkLink(guest);
		assertEquals(PREVIEW, saved.url);
		assertNull(saved.ownerKey);
		assertEquals(ClipShare.PERMANENT, saved.expiresAt);
		String posterUrl = PREVIEW.replace("#claim=", "?poster=" + POSTER + "#claim=");
		ClipLinks.Kept withPoster = new ClipLinks.Kept("test", "Boss", 12, posterUrl, 10, RECORDING, "private", true, true);
		ClipLinks.Kept claimed = client.checkLink(withPoster);
		assertEquals(posterUrl, claimed.ownLink());
		assertNull(claimed.ownerKey);
		assertTrue(claimed.voiceIncluded);
	}

	@Test
	public void missingGuestUploadDoesNotMeanTheSavedShareWasDeleted() throws IOException
	{
		ClipShare client = new ClipShare((method, url, headers, body) ->
		{
			if (url.equals(API + "recordings/" + RECORDING + "/remove"))
			{
				return new ClipShare.Answer(404, "{\"error\":\"recording_not_found\"}");
			}
			assertEquals(API + "read", url);
			return new ClipShare.Answer(200, "{\"recording_id\":\"" + RECORDING + "\",\"part\":\"archive\","
				+ "\"expires_in\":60,\"url\":\"signed\",\"claimed\":true,\"expires_at\":253402214400}");
		}, gson);
		ClipLinks.Kept saved = client.removeGuestLink(kept(PREVIEW));
		assertEquals(PREVIEW, saved.url);
		assertNull(saved.ownerKey);
	}

	@Test
	public void accountCheckGetsOnlyTheShareGrantAndRespectsUpdatedExpiry() throws IOException
	{
		ClipShare client = new ClipShare((method, url, headers, body) ->
		{
			assertEquals("GET", method);
			assertEquals(ClipShare.API + "/media/shares/" + VIEWER, url);
			assertTrue(headers.isEmpty());
			assertNull(body);
			return new ClipShare.Answer(200, "{\"recording_id\":\"" + RECORDING
				+ "\",\"copy\":{\"url\":\"signed\"},\"expires_at\":253402214400}");
		}, gson);
		assertEquals(ReplayLink.share(VIEWER), client.checkLink(kept(ReplayLink.share(VIEWER))).url);
		ClipLinks.Kept saved = client.checkLink(kept(WATCH));
		assertEquals(WATCH, saved.url);
		assertEquals(ClipShare.PERMANENT, saved.expiresAt);
	}

	@Test
	public void checksDistinguishRevocationFromTemporaryErrorsAndRejectUnexpectedUrls() throws IOException
	{
		ClipShare missing = new ClipShare((method, url, headers, body) -> new ClipShare.Answer(404,
			method.equals("GET") ? "{\"error\":\"share_not_found\"}" : "{\"error\":\"recording_not_found\"}"), gson);
		assertNull(missing.checkLink(kept(PREVIEW)));
		assertNull(missing.checkLink(kept(WATCH)));
		for (String invalid : List.of(PREVIEW + "&key=private", WATCH + "/elsewhere", "https://example.org/" + VIEWER))
		{
			ClipShare client = new ClipShare((method, url, headers, body) -> { throw new AssertionError(); }, gson);
			assertNull(client.checkLink(kept(invalid)));
		}
		for (ClipShare.Answer answer : List.of(new ClipShare.Answer(503, "{}"), new ClipShare.Answer(404, "{}"),
			new ClipShare.Answer(200, "{}"), new ClipShare.Answer(200, "bad response")))
		{
			ClipShare client = new ClipShare((method, url, headers, body) -> answer, gson);
			assertThrows(IOException.class, () -> client.checkLink(kept(PREVIEW)));
			assertThrows(IOException.class, () -> client.checkLink(kept(WATCH)));
		}
	}

	@Test
	public void unknownLengthsStayOffTheCard() throws IOException
	{
		for (double seconds : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY})
		{
			share.upload(file, "Boss", "clip.gz", seconds, true, null, percent -> {});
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
			assertEquals(GUEST_ID, request.get("recording_id").getAsString());
			assertEquals("archive", request.get("part").getAsString());
			assertTrue(guest.preview.equals(request.get("preview_token").getAsString()));
			return new ClipShare.Answer(200, "{\"recording_id\":\"" + GUEST_ID + "\",\"part\":\"archive\",\"expires_in\":60,\"url\":\"" + STORAGE + "\"}");
		}, gson);
		assertEquals(STORAGE, host.partyRead(guest));
		assertEquals(0, checks);
		paired = true;
		share.status();
		assertThrows(IOException.class, () -> share.party(file));
		assertEquals(1, uploads.size());
	}

	@Test
	public void partyGrantMustMatchTheRequestedArchiveAndHaveAShortExpiry()
	{
		ClipShare.Guest guest = new ClipShare.Guest(GUEST_ID, "preview", "owner");
		for (String fields : List.of(
			"\"recording_id\":\"other\",\"part\":\"archive\",\"expires_in\":60",
			"\"recording_id\":\"" + GUEST_ID + "\",\"part\":\"other\",\"expires_in\":60",
			"\"recording_id\":\"" + GUEST_ID + "\",\"part\":\"archive\",\"expires_in\":61",
			"\"recording_id\":\"" + GUEST_ID + "\",\"part\":\"archive\",\"expires_in\":0",
			"\"recording_id\":\"" + GUEST_ID + "\",\"part\":\"archive\",\"expires_in\":-1",
			"\"recording_id\":\"" + GUEST_ID + "\",\"part\":\"archive\""))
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
		assertTrue(share(client, file, "Boss", "clip.gz").startsWith(ClipShare.SITE + "/r/gAAAAAAAAQACAAAAAAAAAAQ"));
		assertEquals(2, completions);
		assertThrows(IOException.class, () -> share(client, file, "Boss", "clip.gz"));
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
			IOException error = assertThrows(url, IOException.class, () -> share(client, file, "Boss", "clip.gz"));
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
				if (url.equals(API + "devices") || url.equals(API + "devices/status")) { return respond(method, url, headers, body); }
				assertEquals(API + "uploads", url);
				return answer;
			}, gson);
			IOException error = assertThrows(IOException.class, () -> share(client, file, "Boss", "clip.gz"));
			if (answer.status == 400) { assertEquals("This clip is too big to share.", error.getMessage()); }
		}
	}

	@Test
	public void removingTheInterfaceKeepsSceneRowsAndUnrecognizedLines() throws IOException
	{
		String scene = HEADER + "{\"type\":\"position\",\"payload\":{\"type\":\"osrs.click\"}}\n"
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
		assertTrue(ClipShare.contents(new ByteArrayInputStream(out.toByteArray()), gson).screen);
		byte[] filtered = ClipShare.forUpload(out.toByteArray(), gson, false, null);
		assertFalse(ClipShare.contents(new ByteArrayInputStream(filtered), gson).screen);
		try (GZIPInputStream zip = new GZIPInputStream(new ByteArrayInputStream(filtered)))
		{
			assertEquals(scene, new String(zip.readAllBytes(), UTF_8));
		}
	}

	@Test
	public void guestAndConnectedCopiesStripLegacyVoiceRegardlessOfRowOrder() throws IOException
	{
		String screen = "{\"type\":\"osrs.click\"}\n";
		byte[] local = zipped(TEXT + screen + VOICE);
		for (String rows : List.of(screen + VOICE, VOICE + screen))
		{
			ClipShare.Parts parts = ClipShare.contents(new ByteArrayInputStream(zipped(rows)), gson);
			assertTrue(parts.screen && parts.microphone);
			assertArrayEquals(zipped(TEXT + screen), ClipShare.forUpload(zipped(TEXT + rows), gson, true, null));
		}
		file = zipped(TEXT);
		share.upload(local, "Boss", "clip.e4d", 2, false, null, percent -> {});
		assertEquals(ClipShare.contentHash(file), uploads.get(0).get("content_sha256").getAsString());
		uploads.clear();
		paired = true;
		share.upload(local, "Boss", "clip.e4d", 2, false, null, percent -> {});
		assertEquals(3, completions);
		assertEquals(ClipShare.contentHash(file), uploads.get(0).get("content_sha256").getAsString());
	}

	@Test
	public void abortsBeforeSendingDataIfServerReportsUnexpectedOrInvalidVoiceFlag() throws IOException
	{
		for (String flag : List.of("true", "\"false\"", "null"))
		{
			ClipShare.Answer refusal = new ClipShare.Answer(200, "{\"recording_id\":\"" + GUEST_ID
				+ "\",\"generation\":\"g\",\"token\":\"" + VIEWER + "\",\"voice_included\":" + flag + "}");
			List<String> calls = new ArrayList<>();
			ClipShare older = new ClipShare((method, url, headers, body) ->
			{
				calls.add(url);
				if (url.equals(API + "shares")) { return refusal; }
				if (url.equals(API + "uploads/u/abort")) { return new ClipShare.Answer(200, "{}"); }
				return respond(method, url, headers, body);
			}, gson);
			paired = true;
			IOException failed = assertThrows(IOException.class, () -> older.upload(zipped(TEXT + VOICE), "Boss",
				"clip.e4d", 2, false, null, percent -> {}));
			assertTrue(failed.getMessage().contains("voice"));
			assertEquals(List.of(API + "devices", API + "devices/status", API + "uploads", API + "shares", API + "uploads/u/abort"), calls);
		}
	}

	@Test
	public void bothUploadChoicesRemoveVoiceBeforeTheArchiveAndShareCopy() throws IOException
	{
		String voice = "{\"type\":\"osrs.microphone\",\"payload\":{\"start_s\":0,\"pcm16le\":\"AAAA\"}}\n";
		String screen = "{\"type\":\"osrs.click\"}\n";
		byte[] local = zipped(TEXT + screen + voice);
		byte[] included = ClipShare.forUpload(local, gson, true, null);
		assertArrayEquals(zipped(TEXT + screen), included);
		// The HTTP fake checks every byte of the uploaded archive and each share copy.
		share.upload(local, "Boss", "clip.e4d", 2, false, null, percent -> {});
		uploads.clear();
		paired = true;
		share.upload(zipped(TEXT + voice), "Boss", "clip.e4d", 2, true, null, percent -> {});
		assertEquals(3, completions);
		assertArrayEquals(zipped(TEXT + screen + voice), local);
	}
}
