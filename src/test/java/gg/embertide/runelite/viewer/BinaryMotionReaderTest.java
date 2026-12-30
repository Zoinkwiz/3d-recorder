package gg.embertide.runelite.viewer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class BinaryMotionReaderTest
{
	// Shared with Studio. The second row repeats an actor within one update.
	private static final String FIRST = "AgAGcGxheWVyW+jXhgPE44YDgAgBAQAHbnBjOumbqn+6vQGgkwQCKNgECAo";
	private static final String SECOND = "AgEj7dWGA73lhgMCASAC";
	private static final String THIRD = "AgEAAgO5vQGfkwQ";

	private static String packed(String text)
	{
		return "{'type':'osrs.motion','payload':{'samples':'" + text + "'}}";
	}

	private static String array(double x, double y)
	{
		return "{'type':'osrs.motion','payload':{'samples':[['player'," + x + "," + y + ",0,0,-1,1,-1]]}}";
	}

	private static byte[] file(String encoding, String... rows)
	{
		String osrs = encoding == null ? "" : ",'osrs':{'motion_xy':'" + encoding + "'}";
		String header = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'" + osrs + "}\n";
		return (header + String.join("\n", rows)).replace('\'', '"').getBytes(StandardCharsets.UTF_8);
	}

	private static byte[] gzip(byte[] data) throws IOException
	{
		var out = new ByteArrayOutputStream();
		try (var zip = new GZIPOutputStream(out))
		{
			zip.write(data);
		}
		return out.toByteArray();
	}

	private static Recording read(byte[] data) throws IOException
	{
		return new RecordingReader(TestJson.GSON).read(new ByteArrayInputStream(data));
	}

	@Test
	public void mixedRowsPreserveTheirSeparateHistoriesIncludingAcrossScenes() throws IOException
	{
		byte[] data = file("binary-v1", packed(FIRST), array(4000, 5500), packed(SECOND), array(100, -250),
			"{'type':'mccr.scene','elapsed_s':1}", packed(THIRD));
		var r = read(gzip(data));
		var player = r.scenes.get(0).actors.get("player").motion;
		assertEquals(5, player.size());
		assertEquals(3200.5, player.get(0).x, 0);
		assertEquals(3201.25, player.get(0).y, 0);
		assertEquals(4, player.get(1).x, 0);
		assertEquals(3200.625, player.get(2).x, 0);
		assertEquals(3201.125, player.get(2).y, 0);
		assertEquals(3200.75, player.get(3).x, 0);
		assertEquals(3201, player.get(3).y, 0);
		assertEquals(4.1, player.get(4).x, 0);
		assertEquals(5.25, player.get(4).y, 0);
		var next = r.scenes.get(1).actors.get("player").motion.get(0);
		assertEquals(3200.875, next.x, 0);
		assertEquals(3200.875, next.y, 0);
		assertEquals(512, next.orientation);
		assertEquals(-1, next.animation);
		assertEquals(2, next.frame);
		assertEquals(-1, next.pose);
		var npc = r.scenes.get(1).actors.get("npc:雪").motion.get(0);
		assertEquals(12.125, npc.x, 0);
		assertEquals(34, npc.y, 0);
		assertEquals(1, npc.plane);
		assertEquals(300, npc.animation);
		assertEquals(4, npc.frame);
		assertEquals(5, npc.pose);
	}

	@Test
	public void partyExportIsPlainAndExcludesPrivateRows() throws IOException
	{
		byte[] input = gzip(file("binary-v1", packed(FIRST), array(1000, 3000),
			"{'type':'osrs.microphone','payload':{'voice':'private'}}", packed(SECOND), array(-25, 20), packed(THIRD)));
		byte[] clip = PartyClip.scene(TestJson.GSON, new ByteArrayInputStream(input));
		try (var in = new GZIPInputStream(new ByteArrayInputStream(clip)))
		{
			String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			assertFalse(text.contains("motion_xy"));
			assertFalse(text.contains("private"));
			assertFalse(text.contains(FIRST));
		}
		for (byte[] bytes : new byte[][]{input, clip})
		{
			var player = new PartyClip(TestJson.GSON, bytes).recording.scenes.get(0).actors.get("player").motion;
			assertEquals(6, player.size());
			assertEquals(0.975, player.get(4).x, 0);
			assertEquals(3.02, player.get(4).y, 0);
			assertEquals(3200.875, player.get(5).x, 0);
		}
	}

	@Test
	public void plainAndDeltaFilesStillPlayAndEachFileStartsFresh() throws IOException
	{
		var reader = new RecordingReader(TestJson.GSON);
		reader.read(new ByteArrayInputStream(file("binary-v1", packed(FIRST))));
		assertThrows(IOException.class, () -> reader.read(new ByteArrayInputStream(file("binary-v1", packed(SECOND)))));
		for (byte[] bytes : new byte[][]{
			gzip(file("delta-milli", array(5250, 9800), array(-345, 5))),
			file(null, array(5.25, 9.8), array(4.905, 9.805))})
		{
			var track = reader.read(new ByteArrayInputStream(bytes)).scenes.get(0).actors.get("player").motion;
			assertEquals(5.25, track.get(0).x, 0);
			assertEquals(4.905, track.get(1).x, 0);
			assertEquals(9.805, track.get(1).y, 0);
		}
		assertThrows(IOException.class, () -> read(file("binary-v2", array(5, 2))));
	}

	private static String encoded(int... values)
	{
		byte[] bytes = new byte[values.length];
		for (int i = 0; i < values.length; i++) bytes[i] = (byte) values[i];
		return Base64.getEncoder().withoutPadding().encodeToString(bytes);
	}

	@Test
	public void rejectsMalformedSamplesEvenWhenPlayablePositionsPrecedeThem()
	{
		String[] malformed = {"", "!", "AA==", "AB", FIRST.substring(0, FIRST.length() - 2), FIRST,
			encoded(1, 3, 0), // undefined reference
			encoded(1, 1, 128), // reserved mask bit
			encoded(1, 1, 0, 0), // trailing byte
			encoded(1, 0, 0, 0), // empty id
			encoded(1, 0, 1, 255, 0), // malformed UTF-8
			encoded(1, 0, 129, 1), // oversized id
			encoded(128, 0), // overlong LEB128
			encoded(129, 128, 1), // too many samples
			encoded(1, 1, 1, 255, 255, 255, 255, 16), // more than 32 bits
			encoded(1, 1, 1, 254, 255, 255, 255, 15), // change overflows actor history
			encoded(1, 1, 4, 8)}; // invalid plane
		for (String invalid : malformed)
		{
			assertThrows(invalid, IOException.class, () -> read(file("binary-v1", packed(FIRST), packed(invalid))));
		}
	}

	@Test
	public void smallPackedRowCannotExceedTheExpandedLineBudget()
	{
		var bytes = new ByteArrayOutputStream();
		bytes.writeBytes(new byte[]{(byte) 128, (byte) 128, 1, 0, (byte) 128, 1});
		bytes.writeBytes("a".repeat(128).getBytes(StandardCharsets.UTF_8));
		bytes.write(0);
		for (int i = 1; i < 16_384; i++)
		{
			bytes.write(1);
			bytes.write(0);
		}
		byte[] data = file("binary-v1", packed(Base64.getEncoder().withoutPadding().encodeToString(bytes.toByteArray())));
		IOException error = assertThrows(IOException.class, () -> read(data));
		assertTrue(error.getMessage().contains("line budget"));
	}
}
