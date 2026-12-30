package gg.embertide.runelite.viewer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class RawRecordingReaderTest {
	private static final byte[] MAGIC = {'E', '4', 'D', 1};
	private static final String HEADER = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs',"
		+ "'source':{'account':'private'},'osrs':{}}";
	private static final String TEMPLATE = "{'id':'demo:r2','ts':'2026-12-28T03:04:05.995000001Z','elapsed_s':0.0,"
		+ "'type':'osrs.motion','payload':{'dimension':'osrs:surface','samples':[]}}";
	private static final byte[] FIRST = packet("AgAGcGxheWVyW+jXhgPE44YDgAgBAQAHbnBjOumbqn+6vQGgkwQCKNgECAo");
	private static final byte[] SECOND = packet("AgEj7dWGA73lhgMCASAC");
	private static final byte[] THIRD = packet("AgEAAgO5vQGfkwQ");
	private static final byte[] BOATS = blob("[['boat:2',10.25,11.125,0,0,0]]");
	private static final byte[] DELTA = join(unsigned(3), unsigned(200), unsigned(1));

	private static byte[] packet(String text) { return Base64.getDecoder().decode(text); }

	private static byte[] join(byte[]... parts) {
		var out = new ByteArrayOutputStream();
		for (var part : parts) out.writeBytes(part);
		return out.toByteArray();
	}

	private static byte[] unsigned(int n) {
		var out = new ByteArrayOutputStream();
		while ((n & ~127) != 0) {
			out.write(n | 128);
			n >>>= 7;
		}
		out.write(n);
		return out.toByteArray();
	}

	private static byte[] text(String s) { return s.replace('\'', '"').getBytes(StandardCharsets.UTF_8); }

	private static byte[] blob(String s) {
		byte[] bytes = text(s);
		return join(unsigned(bytes.length), bytes);
	}

	private static byte[] frame(int tag, byte[]... parts) {
		byte[] body = join(parts);
		return join(new byte[]{(byte) tag}, unsigned(body.length), body);
	}

	private static byte[] raw(byte[]... rows) { return join(MAGIC, frame(0, text(HEADER)), join(rows)); }

	private static byte[] gzip(byte[] data) throws IOException {
		var out = new ByteArrayOutputStream();
		try (var zip = new GZIPOutputStream(out)) { zip.write(data); }
		return out.toByteArray();
	}

	private static Recording read(byte[] data) throws IOException {
		return new RecordingReader(TestJson.GSON).read(new ByteArrayInputStream(data));
	}

	@Test
	public void binaryRowsStayStrictWithTheClientAdapter() throws IOException {
		for (String json : new String[]{"{'type':'mccr.header'}", "{\"type\":\"mccr.header\"} {}", "{type:1}"}) {
			var data = join(MAGIC, frame(0, json.getBytes(StandardCharsets.UTF_8)));
			var reader = new RawRecordingReader(TestJson.GSON, new ByteArrayInputStream(data));
			assertThrows(IOException.class, reader::next);
		}
	}

	@Test
	public void clocksAndBoatsExpandWithoutMutatingEarlierRows() throws IOException {
		var data = raw(frame(1, blob(TEMPLATE), FIRST), frame(2, DELTA, SECOND),
			frame(6, unsigned(1), unsigned(200), unsigned(2000), BOATS, THIRD), frame(2, unsigned(1), new byte[]{0, 0, 0}));
		var rows = new RawRecordingReader(TestJson.GSON, new ByteArrayInputStream(data));
		assertEquals("mccr.header", rows.next().get("type").getAsString());
		var a = rows.next();
		a.getAsJsonObject("payload").remove("dimension");
		var b = rows.next();
		var c = rows.next();
		var d = rows.next();
		assertNull(rows.next());
		assertEquals("demo:r2", a.get("id").getAsString());
		assertEquals("demo:r5", b.get("id").getAsString());
		assertEquals("demo:r6", c.get("id").getAsString());
		assertEquals("2026-12-28T03:04:06.015Z", b.get("ts").getAsString());
		assertEquals("2026-12-28T03:04:06.035001Z", c.get("ts").getAsString());
		assertEquals(0.04, d.get("elapsed_s").getAsDouble(), 0);
		assertEquals("osrs:surface", b.getAsJsonObject("payload").get("dimension").getAsString());
		assertFalse(b.getAsJsonObject("payload").has("boats"));
		assertFalse(d.getAsJsonObject("payload").has("boats"));
		var payload = c.getAsJsonObject("payload");
		assertEquals("boat:2", payload.getAsJsonArray("boats").get(0).getAsJsonArray().get(0).getAsString());
		assertEquals(3200.875, payload.getAsJsonArray("samples").get(0).getAsJsonArray().get(1).getAsDouble(), 0);
		assertEquals("npc:雪", payload.getAsJsonArray("samples").get(1).getAsJsonArray().get(0).getAsString());
	}

	@Test
	public void absoluteFallbackAndSceneDoNotResetBinaryActorHistory() throws IOException {
		var data = raw(frame(5, blob(TEMPLATE), BOATS, FIRST),
			frame(0, text("{'type':'osrs.motion','payload':{'samples':[['player',1.125,2,0,0,-1,0,-1,42]]}}")),
			frame(2, DELTA, SECOND), frame(0, text("{'type':'mccr.scene','elapsed_s':1}")),
			frame(1, blob(TEMPLATE.replace("0.0,", "1.0,").replace("surface", "other")), THIRD));
		for (var bytes : new byte[][]{data, gzip(data)}) {
			var r = read(bytes);
			assertEquals(6, r.rows);
			assertEquals(1, r.duration, 0);
			var player = r.scenes.get(0).actors.get("player").motion;
			assertEquals(4, player.size());
			assertEquals(1.125, player.get(1).x, 0);
			assertEquals(3200.625, player.get(2).x, 0);
			assertEquals(0.02, player.get(3).t, 0);
			var next = r.scenes.get(1).actors.get("player").motion.get(0);
			assertEquals(3200.875, next.x, 0);
			assertEquals(512, next.orientation);
			assertEquals(2, next.frame);
		}
	}

	@Test
	public void partyExportExpandsRawFramesAndStripsPrivateRows() throws IOException {
		var data = raw(frame(1, blob(TEMPLATE), FIRST),
			frame(0, text("{'type':'osrs.microphone','payload':{'pcm16le':'private'}}")),
			frame(0, text("{'type':'osrs.inventory','payload':{'items':['private']}}")),
			frame(6, DELTA, BOATS, SECOND), frame(0, text("{'type':'mccr.capture_end','elapsed_s':2}")));
		byte[] clip = PartyClip.scene(TestJson.GSON, new ByteArrayInputStream(gzip(data)));
		try (var stream = new GZIPInputStream(new ByteArrayInputStream(clip))) {
			String lines = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
			assertTrue(lines.startsWith("{"));
			assertTrue(lines.contains("boat:2"));
			assertFalse(lines.contains("private"));
			assertFalse(lines.contains("demo:r"));
			assertFalse(lines.contains("motion_xy"));
		}
		var r = new PartyClip(TestJson.GSON, clip).recording;
		assertEquals(4, r.rows);
		assertEquals(2, r.duration, 0);
		assertEquals(3200.75, r.scenes.get(0).actors.get("player").motion.get(2).x, 0);
	}

	@Test
	public void invalidFramingAndClocksFailEvenAfterPlayableRows() {
		var anchor = frame(1, blob(TEMPLATE), FIRST);
		for (var bytes : new byte[][]{
			new byte[]{'E','4','D',2}, MAGIC, join(MAGIC, anchor),
			join(MAGIC, frame(0, text(HEADER.replace("{}", "{'motion_xy':'binary-v1'}"))), anchor),
			raw(frame(2, DELTA, FIRST)),
			raw(anchor, new byte[]{0, (byte) 128, 0}),
			raw(anchor, new byte[]{0, 2, '{'}),
			raw(anchor, new byte[]{0, (byte) 128, (byte) 128, (byte) 128, 1}),
			raw(anchor, join(new byte[]{0}, unsigned(RecordingReader.MAX_LINE + 1))),
			raw(anchor, frame(4, text("{}"))), raw(anchor, frame(9, text("{}"))),
			raw(anchor, frame(0, new byte[]{'{', '"', (byte) 255, '"', ':', '0', '}'})),
			raw(anchor, frame(0, text("{'k':" + "[".repeat(32) + "]".repeat(32) + "}"))),
			raw(anchor, frame(1, blob(TEMPLATE.replace("demo:r2", "demo:r02")), SECOND)),
			raw(anchor, frame(1, blob(TEMPLATE.replace("0.0,", "0.00001,")), SECOND)),
			raw(anchor, frame(1, blob(TEMPLATE.replace("Z", "+00:00")), SECOND)),
			raw(anchor, frame(1, blob(TEMPLATE.replace("[]", "[1]")), SECOND)),
			raw(anchor, frame(2, new byte[]{0, 1, 0}, SECOND)),
			raw(anchor, frame(2, unsigned(Integer.MAX_VALUE), new byte[]{1, 0}, SECOND)),
			raw(anchor, frame(2, unsigned(1), unsigned(108_000_001), unsigned(0), SECOND)),
			raw(anchor, frame(2, DELTA, SECOND, new byte[]{0})),
			raw(anchor, frame(6, DELTA, blob("{}"), SECOND)),
			raw(anchor, frame(6, DELTA, unsigned(900), SECOND))
		}) assertThrows(IOException.class, () -> read(bytes));
	}

	@Test
	public void countsTheRepeatedTemplateAgainstExpansionLimits() {
		String large = TEMPLATE.replace("surface", "x".repeat(1024 * 1024));
		var changes = new byte[128][];
		for (int i = 0; i < changes.length; i++) changes[i] = frame(2, DELTA, new byte[]{0});
		var data = raw(frame(1, blob(large), FIRST), join(changes));
		var error = assertThrows(IOException.class, () -> read(data));
		assertTrue(error.getMessage(), error.getMessage().contains("128 MiB"));
	}
}
