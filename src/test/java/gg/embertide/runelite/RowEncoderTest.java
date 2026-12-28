package gg.embertide.runelite;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class RowEncoderTest
{
	private final Gson gson = new Gson();

	private JsonObject row(String samples)
	{
		return gson.fromJson("{'type':'osrs.motion','payload':{'boats':[['boat',4.5,6.5]],'samples':"
			+ samples + ",'other':null},'text':'café & <test>'}", JsonObject.class);
	}

	private static byte[] line(Gson gson, JsonObject record)
	{
		return (gson.toJson(record) + "\n").getBytes(StandardCharsets.UTF_8);
	}

	private static void check(Gson gson, RowEncoder encoder, JsonObject row) throws IOException
	{
		byte[] original = line(gson, row);
		byte[] encoded = encoder.encode(row);
		if (encoder.raw())
		{
			var frame = new ByteArrayInputStream(encoded);
			assertEquals(0, frame.read());
			assertEquals(original.length - 1, RawFrames.readUnsigned(frame));
			assertArrayEquals(java.util.Arrays.copyOf(original, original.length - 1), frame.readAllBytes());
		}
		else assertArrayEquals(original, encoded);
		assertEquals(original.length, encoder.plain());
		assertArrayEquals(original, line(gson, row));
	}

	@Test
	public void unsupportedBatchesRemainAbsoluteAndPreserveGsonFormatting() throws IOException
	{
		String mixed = "null,1,{},['short',1],['bad',null,1],[3,5,8],['string','1',2]";
		JsonObject original = row("[" + mixed + ",['a&雪',0.5,2.2,4,{'a':null},'\u2028',null]]");
		for (Gson format : new Gson[]{gson, new GsonBuilder().serializeNulls().disableHtmlEscaping().create()})
		{
			check(format, new RowEncoder(format, true), original);
			check(format, new RowEncoder(format, false), original);
		}
	}

	@Test
	public void plainBudgetMatchesGsonAtDecimalBoundaries() throws IOException
	{
		JsonObject original = row("[]");
		JsonArray samples = original.getAsJsonObject("payload").getAsJsonArray("samples");
		for (Number n : new Number[]{-0.0, 0.0, -10.5, 0.00099, 0.001, 0.01, 0.1, 1.0, 9.999, 10.0, 99.01, 100.001,
			1000.50, 3200.875, 9_999_999.999, 10_000_000.0, 3.1415926, 1.0f, 1, Long.MIN_VALUE, Double.MAX_VALUE,
			Double.MIN_VALUE, new BigDecimal("1.2300"), new BigDecimal("1E+20")})
		{
			JsonArray sample = new JsonArray();
			sample.add("actor:" + samples.size());
			sample.add(n);
			sample.add(3210.750);
			samples.add(sample);
		}
		RowEncoder encoder = new RowEncoder(gson, true);
		check(gson, encoder, original);
		encoder.kept();
		original.addProperty("type", "chat.message");
		check(gson, encoder, original);
	}

	@Test
	public void queuedBytesMatchGsonAcrossWriterReuseAndBufferGrowth() throws IOException
	{
		var record = new JsonObject();
		var values = new JsonArray();
		for (int n : new int[]{Integer.MIN_VALUE, -10000, -10, -1, 0, 9, 10, 99, 100, 1000000, Integer.MAX_VALUE})
		{
			values.add(n);
		}
		values.add(Long.MIN_VALUE);
		values.add(new BigDecimal("1.2300"));
		values.add(-0.0);
		values.add("a\\\"&\n雪🌊\u2028\ud800");
		values.add(com.google.gson.JsonNull.INSTANCE);
		record.add("escaped <key>", values);
		record.addProperty("zero", 0);
		record.add("optional", com.google.gson.JsonNull.INSTANCE);
		var writer = new RowWriter();
		for (Gson format : new Gson[]{gson, new GsonBuilder().setPrettyPrinting().serializeNulls().create(),
			new GsonBuilder().generateNonExecutableJson().disableHtmlEscaping().create(), gson})
		{
			byte[] first = writer.line(format, record);
			var large = new JsonObject();
			large.addProperty("large", "x".repeat(270000) + "雪🌊");
			assertArrayEquals(line(format, large), writer.line(format, large));
			assertArrayEquals(line(format, record), first);
			check(format, new RowEncoder(format, true), record);
		}
	}
}
