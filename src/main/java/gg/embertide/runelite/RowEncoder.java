package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A recording's rows as the bytes of its file, in order: with motion compacted, each actor's x and y are the change since
 * the row before, so one encoder writes one recording. Not thread safe; its owner takes turns.
 */
final class RowEncoder
{
	private final Gson gson;
	private final TypeAdapter<JsonElement> json;
	private final boolean compact;
	private final RowWriter text = new RowWriter();
	private final Map<String, Position> positions = new HashMap<>();
	private final List<Position> moved = new ArrayList<>();
	private int plain;
	private boolean microphone, pendingMicrophone;

	/** Stays with the encoded rows when a file adopts a clip. */
	boolean hasMicrophone() { return microphone; }

	/** Reuse one pair of committed and pending coordinates for each actor across all its samples. */
	private static final class Position
	{
		long x, y, nextX, nextY;
		boolean pending;
	}

	RowEncoder(Gson gson, boolean compact)
	{
		this.gson = gson;
		this.json = gson.getAdapter(JsonElement.class);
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
		// A row rejected by the file budget cannot affect the next row's deltas.
		for (Position p : moved) { p.pending = false; }
		moved.clear();
		JsonElement type = record.get("type");
		pendingMicrophone = type != null && type.isJsonPrimitive() && RowTypes.MICROPHONE.equals(type.getAsString());
		JsonElement payload = record.get("payload");
		if (!compact || type == null || !type.isJsonPrimitive() || !RowTypes.MOTION.equals(type.getAsString())
			|| payload == null || !payload.isJsonObject() || !payload.getAsJsonObject().has("samples")
			|| !payload.getAsJsonObject().get("samples").isJsonArray())
		{
			byte[] row = text.line(gson, record);
			plain = row.length;
			return row;
		}

		// Only x and y change. Count the difference in their ASCII lengths as we write the compact row,
		// so neither a second JSON tree nor a second serialization is needed for the plain byte budget.
		plain = 0;
		try
		{
			JsonWriter writer = text.begin(gson);
			writeObject(writer, record, false);
			byte[] row = text.finish();
			plain += row.length;
			return row;
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
	}

	/** The last row's length as readers expand it. */
	int plain() { return plain; }

	void kept()
	{
		microphone |= pendingMicrophone;
		for (Position p : moved)
		{
			p.x = p.nextX;
			p.y = p.nextY;
			p.pending = false;
		}
		moved.clear();
	}

	private void writeObject(JsonWriter writer, JsonObject object, boolean payload) throws IOException
	{
		writer.beginObject();
		for (Map.Entry<String, JsonElement> member : object.entrySet())
		{
			String key = member.getKey();
			JsonElement value = member.getValue();
			writer.name(key);
			if (!payload && "payload".equals(key)) { writeObject(writer, value.getAsJsonObject(), true); }
			else if (payload && "samples".equals(key))
			{
				writer.beginArray();
				for (JsonElement sample : value.getAsJsonArray()) { writeSample(writer, sample); }
				writer.endArray();
			}
			else { json.write(writer, value); }
		}
		writer.endObject();
	}

	private void writeSample(JsonWriter writer, JsonElement element) throws IOException
	{
		JsonArray sample = element.isJsonArray() ? element.getAsJsonArray() : null;
		if (sample == null || sample.size() < 3 || !isString(sample.get(0)) || !isNumber(sample.get(1)) || !isNumber(sample.get(2)))
		{
			json.write(writer, element);
			return;
		}
		String id = sample.get(0).getAsString();
		Position p = positions.computeIfAbsent(id, ignored -> new Position());
		long x = Math.round(sample.get(1).getAsDouble() * 1000.0);
		long y = Math.round(sample.get(2).getAsDouble() * 1000.0);
		// The same actor can occur more than once in a single motion row.
		writer.beginArray().value(id);
		writeCoordinate(writer, sample.get(1), x, x - (p.pending ? p.nextX : p.x));
		writeCoordinate(writer, sample.get(2), y, y - (p.pending ? p.nextY : p.y));
		for (int i = 3; i < sample.size(); i++) { json.write(writer, sample.get(i)); }
		writer.endArray();
		if (!p.pending) { moved.add(p); }
		p.pending = true;
		p.nextX = x;
		p.nextY = y;
	}

	private void writeCoordinate(JsonWriter writer, JsonElement original, long milli, long delta) throws IOException
	{
		String value = Long.toString(delta);
		writer.jsonValue(value);
		plain += coordinateLength(original, milli) - value.length();
	}

	/** Capture writes doubles in thousandths of a tile. Other numbers retain Gson's own spelling. */
	private static int coordinateLength(JsonElement original, long milli)
	{
		Number number = original.getAsNumber();
		if (number instanceof Double && milli > 0 && milli < 10_000_000_000L && number.doubleValue() == milli / 1000.0)
		{
			// Double.toString uses non-scientific notation from 0.001 through values below 1e7,
			// drops trailing zeros and keeps at least one decimal place.
			int digits = 1;
			for (long whole = milli / 1000; whole >= 10; whole /= 10) { digits++; }
			return digits + 1 + (milli % 10 != 0 ? 3 : milli % 100 != 0 ? 2 : 1);
		}
		return number.toString().length();
	}

	private static boolean isString(JsonElement e) { return e.isJsonPrimitive() && e.getAsJsonPrimitive().isString(); }

	private static boolean isNumber(JsonElement e) { return e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber(); }
}
