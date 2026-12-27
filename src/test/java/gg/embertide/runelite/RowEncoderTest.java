package gg.embertide.runelite;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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

	private static void check(Gson gson, RowEncoder encoder, JsonObject row, JsonObject expected)
	{
		byte[] original = line(gson, row);
		assertArrayEquals(line(gson, expected), encoder.encode(row));
		assertEquals(original.length, encoder.plain());
		assertArrayEquals(original, line(gson, row));
	}

	@Test
	public void onlyCommittedRowsAffectLaterDeltas()
	{
		RowEncoder encoder = new RowEncoder(gson, true);
		check(gson, encoder, row("[['a',0.001,2],['b',4,0],['a',1,1.5]]"),
			row("[['a',1,2000],['b',4000,0],['a',999,-500]]"));
		encoder.kept();
		check(gson, encoder, row("[['b',5,5],['c',10,10]]"), row("[['b',1000,5000],['c',10000,10000]]"));
		// The file budget refused the previous row. No call to kept().
		check(gson, encoder, row("[['a',1.05,1.25],['b',3,0.5],['c',11,11]]"),
			row("[['a',50,-250],['b',-1000,500],['c',11000,11000]]"));
	}

	@Test
	public void onlyValidCoordinatesChangeAndGsonFormattingIsPreserved()
	{
		String mixed = "null,1,{},['short',1],['bad',null,1],[3,5,8],['string','1',2]";
		JsonObject original = row("[" + mixed + ",['a&雪',0.5,2.2,4,{'a':null},'\u2028',null]]");
		JsonObject expected = row("[" + mixed + ",['a&雪',500,2200,4,{'a':null},'\u2028',null]]");
		for (Gson format : new Gson[]{gson, new GsonBuilder().setPrettyPrinting().serializeNulls().disableHtmlEscaping().create()})
		{
			check(format, new RowEncoder(format, true), original, expected);
			check(format, new RowEncoder(format, false), original, original);
		}
	}

	@Test
	public void plainBudgetMatchesGsonAtDecimalBoundaries()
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
		JsonObject expected = original.deepCopy();
		for (JsonElement element : expected.getAsJsonObject("payload").getAsJsonArray("samples"))
		{
			JsonArray sample = element.getAsJsonArray();
			for (int i = 1; i <= 2; i++)
			{
				sample.set(i, new com.google.gson.JsonPrimitive(Math.round(sample.get(i).getAsDouble() * 1000)));
			}
		}
		RowEncoder encoder = new RowEncoder(gson, true);
		check(gson, encoder, original, expected);
		encoder.kept();
		original.addProperty("type", "chat.message");
		check(gson, encoder, original, original);
	}
}
