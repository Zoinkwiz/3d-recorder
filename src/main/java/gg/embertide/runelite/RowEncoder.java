package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.HashMap;
import java.util.Map;

/**
 * A recording's rows as the bytes of its file, in order: with motion compacted, each actor's x and y are the change since
 * the row before, so one encoder writes one recording. Not thread safe; its owner takes turns.
 */
final class RowEncoder
{
	private final Gson gson;
	private final boolean compact;
	private final RowWriter text = new RowWriter();
	private final Map<String, long[]> lastXY = new HashMap<>();
	/** The last row's positions, taken up only once the row is kept. */
	private final Map<String, long[]> moved = new HashMap<>();
	private int plain;

	RowEncoder(Gson gson, boolean compact)
	{
		this.gson = gson;
		this.compact = compact;
	}

	/** Whether a recording with this header has its motion compacted. */
	static boolean compacts(JsonObject header)
	{
		return header.has("osrs") && header.get("osrs").isJsonObject();
	}

	/** The row's line. Call {@link #kept} once it is part of the recording. */
	byte[] encode(JsonObject record)
	{
		moved.clear();
		byte[] row = text.line(gson, record);
		plain = row.length;
		JsonObject compacted = compact ? compactMotion(record) : null;
		return compacted == null ? row : text.line(gson, compacted);
	}

	/** The last row's length as readers expand it. */
	int plain() { return plain; }

	void kept() { lastXY.putAll(moved); }

	/** An osrs.motion row with x and y as thousandths, sharing the rest with the row; null for any other row. */
	private JsonObject compactMotion(JsonObject record)
	{
		JsonElement type = record.get("type");
		JsonElement payload = record.get("payload");
		if (type == null || !RowTypes.MOTION.equals(type.getAsString()) || payload == null || !payload.isJsonObject()
			|| !payload.getAsJsonObject().has("samples") || !payload.getAsJsonObject().get("samples").isJsonArray())
		{
			return null;
		}
		JsonArray samples = new JsonArray();
		for (JsonElement element : payload.getAsJsonObject().getAsJsonArray("samples"))
		{
			JsonArray sample = element.isJsonArray() ? element.getAsJsonArray() : null;
			if (sample == null || sample.size() < 3 || !isString(sample.get(0)) || !isNumber(sample.get(1)) || !isNumber(sample.get(2)))
			{
				samples.add(element);
				continue;
			}
			String id = sample.get(0).getAsString();
			long x = Math.round(sample.get(1).getAsDouble() * 1000.0);
			long y = Math.round(sample.get(2).getAsDouble() * 1000.0);
			long[] seen = moved.containsKey(id) ? moved.get(id) : lastXY.get(id);
			JsonArray compacted = new JsonArray(sample.size());
			for (int i = 0; i < sample.size(); i++)
			{
				compacted.add(i == 1 ? new JsonPrimitive(seen == null ? x : x - seen[0])
					: i == 2 ? new JsonPrimitive(seen == null ? y : y - seen[1]) : sample.get(i));
			}
			samples.add(compacted);
			moved.put(id, new long[]{x, y});
		}
		return replaced(record, "payload", replaced(payload.getAsJsonObject(), "samples", samples));
	}

	/** A shallow copy with one member replaced, members in the same order. */
	private static JsonObject replaced(JsonObject object, String key, JsonElement value)
	{
		JsonObject copy = new JsonObject();
		for (Map.Entry<String, JsonElement> member : object.entrySet())
		{
			copy.add(member.getKey(), key.equals(member.getKey()) ? value : member.getValue());
		}
		return copy;
	}

	private static boolean isString(JsonElement e) { return e.isJsonPrimitive() && e.getAsJsonPrimitive().isString(); }

	private static boolean isNumber(JsonElement e) { return e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber(); }
}
