package gg.embertide.runelite;

import com.google.gson.*;
import gg.embertide.runelite.viewer.RawRecordingReader;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import org.junit.Test;
import static org.junit.Assert.*;

public class BinaryMotionTest
{
	private final Gson gson = new Gson();
	private final RowEncoder encoder = new RowEncoder(gson, true);
	static final String FIRST = "[['player',3200.5,3201.25,0,512,-1,0,-1],['npc:雪',12.125,34.0,1,20,300,4,5]]";
	static final String SECOND = "[['player',3200.625,3201.125,0,512,-1,1,-1],['player',3200.75,3201.0,0,512,-1,2,-1]]";
	static final String THIRD = "[['player',3200.875,3200.875,0,512,-1,2,-1],['npc:雪',12.125,34.0,1,20,300,4,5]]";
	// Independent wire vector shared with the Studio and example readers.
	private static final String VECTOR =
		"RTREAQBCeyJ0eXBlIjoibWNjci5oZWFkZXIiLCJmb3JtYXQiOiJtY2NyLzAuMSIsImdhbWUiOiJvc3JzIiwib3NycyI6e319"
		+ "Ab0BjwF7ImlkIjoiZGVtbzpyMiIsInRzIjoiMjAyNi0xMi0yOFQwMzowNDowNS45OTUwMDAwMDFaIiwiZWxhcHNlZF9zIjow"
		+ "LjAsInR5cGUiOiJvc3JzLm1vdGlvbiIsInBheWxvYWQiOnsiZGltZW5zaW9uIjoib3NyczpzdXJmYWNlIiwic2FtcGxlcyI6"
		+ "W119fQIABnBsYXllclvo14YDxOOGA4AIAQEAB25wYzrpm6p/ur0BoJMEAijYBAgKAhMDyAEBAgEj7dWGA73lhgMCASACBjAB"
		+ "yAHQDx9bWyJib2F0OjIiLDEwLjI1LDExLjEyNSwwLDAsMF1dAgEAAgO5vQGfkwQAE3sidHlwZSI6Im1jY3IuZW5kIn0=";

	private JsonObject motion(String id, String time, double elapsed, String samples)
	{
		var row = new JsonObject();
		row.addProperty("id", id);
		row.addProperty("ts", time);
		row.addProperty("elapsed_s", elapsed);
		row.addProperty("type", RowTypes.MOTION);
		var data = new JsonObject();
		data.addProperty("dimension", "osrs:surface");
		data.add("samples", gson.fromJson(samples, JsonArray.class));
		row.add("payload", data);
		return row;
	}

	private byte[] encode(JsonObject row)
	{
		String original = gson.toJson(row);
		byte[] data = encoder.encode(row);
		assertEquals(original, gson.toJson(row));
		assertEquals(original.getBytes(StandardCharsets.UTF_8).length + 1, encoder.plain());
		return data;
	}

	private final ByteArrayOutputStream out = new ByteArrayOutputStream();

	private void append(JsonObject row, int tag)
	{
		byte[] data = encode(row);
		assertEquals(tag, data[RowTypes.HEADER.equals(row.get("type").getAsString()) ? 4 : 0]);
		out.writeBytes(data);
		encoder.kept();
	}

	private void header()
	{
		append(gson.fromJson("{'type':'mccr.header','format':'mccr/0.1','game':'osrs','osrs':{}}", JsonObject.class), 0);
	}

	@Test
	public void sharedVectorStagesActorClockAndMetadataUntilAccepted()
	{
		header();
		String time = "2026-12-28T03:04:05.995000001Z";
		encode(motion("demo:r1", time, 0, "[['discard',0.0,0.0,0,0,0,0,0]]"));
		append(motion("demo:r2", time, 0, FIRST), 1);
		var rejected = motion("demo:r3", time, 0, THIRD);
		rejected.addProperty("user_id", "discard");
		encode(rejected);
		append(motion("demo:r5", "2026-12-28T03:04:06.015Z", 0.02, SECOND), 2);
		var third = motion("demo:r6", "2026-12-28T03:04:06.035001Z", 0.04, THIRD);
		third.getAsJsonObject("payload").add("boats", gson.fromJson("[['boat:2',10.25,11.125,0,0,0]]", JsonArray.class));
		append(third, 6);
		append(gson.fromJson("{'type':'mccr.end'}", JsonObject.class), 0);
		assertArrayEquals(Base64.getDecoder().decode(VECTOR), out.toByteArray());
	}

	@Test
	public void fallbackIsAbsoluteAndDoesNotChangeTheDictionaryOrClock() throws Exception
	{
		header();
		String time = "2026-12-28T03:04:05Z";
		var first = motion("one:r1", time, 0, FIRST);
		append(first, 1);
		var malformed = motion("one:r2", time, 0, "[['player',1,2,0,0,-1,0,-1],['other',2,3]]");
		append(malformed, 0);
		var second = motion("one:r3", time, 0, SECOND);
		append(second, 2);
		var reader = new RawRecordingReader(gson, new ByteArrayInputStream(out.toByteArray()));
		reader.next();
		assertEquals(first, reader.next());
		assertEquals(malformed, reader.next());
		assertEquals(second, reader.next());
		assertNull(reader.next());
	}

	@Test
	public void changesOfMetadataAndLargeClockJumpsReanchor()
	{
		String time = "2026-01-01T00:00:00Z";
		append(motion("one:r1", time, 0, FIRST), 1);
		append(motion("two:r2", time, 0, SECOND), 1);
		append(motion("two:r3", "2026-01-01T00:00:05Z", 0, THIRD), 1);
		var other = motion("two:r4", "2026-01-01T00:00:05Z", 0, FIRST);
		other.getAsJsonObject("payload").addProperty("extra", "雪 & <x>");
		append(other, 1);
		other.addProperty("id", "two:r5");
		append(other, 2);
		other.addProperty("elapsed_s", 0.00001);
		append(other, 0);
	}

	@Test
	public void budgetsDecodedCoordinatesAndClocksEvenForIntegerInput() throws IOException
	{
		header();
		var row = motion("demo:r3", "2026-12-28T03:04:05Z", 0, "[['actor',0,1,0,0,0,0,0]]");
		row.addProperty("elapsed_s", 0);
		out.writeBytes(encoder.encode(row));
		var reader = new RawRecordingReader(gson, new ByteArrayInputStream(out.toByteArray()));
		reader.next();
		assertEquals(gson.toJson(reader.next()).getBytes(StandardCharsets.UTF_8).length + 1, encoder.plain());
	}

	@Test
	public void recoveryCopiesExactlyTheFlushedFrames() throws IOException
	{
		byte[] data = Base64.getDecoder().decode(VECTOR);
		int prefix = data.length - 21; // Final tag, length and {"type":"mccr.end"}.
		RawFrames.copyPrefix(new ByteArrayInputStream(data, 0, data.length - 1), out, 4);
		assertArrayEquals(Arrays.copyOf(data, prefix), out.toByteArray());
		try
		{
			RawFrames.copyPrefix(new ByteArrayInputStream(data, 0, prefix - 1), out, 4);
			fail("A damaged confirmed frame must prevent appending further deltas");
		}
		catch (EOFException expected) { }
	}

	@Test
	public void zeroChangesAndRejectedDuplicateSamplesPreserveEveryField() throws IOException
	{
		header();
		String time = "2026-01-01T00:00:00Z";
		var first = motion("test:r1", time, 0, FIRST);
		var second = motion("test:r2", time, 0, SECOND);
		var unchanged = motion("test:r3", time, 0, "[['player',3200.75,3201.0,0,512,-1,2,-1]]");
		var last = motion("test:r5", time, 0, THIRD);
		append(first, 1);
		append(second, 2);
		append(unchanged, 2);
		encode(motion("test:r4", time, 0, SECOND));
		append(last, 2);
		var reader = new RawRecordingReader(gson, new ByteArrayInputStream(out.toByteArray()));
		reader.next();
		for (var row : new JsonObject[]{first, second, unchanged, last}) assertEquals(row, reader.next());
	}
}
