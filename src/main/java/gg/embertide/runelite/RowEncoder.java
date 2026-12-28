package gg.embertide.runelite;

import com.google.gson.*;
import com.google.gson.stream.JsonWriter;
import java.io.*;
import java.util.*;

// Stage deltas and the voice flag during encode. Only kept() advances the committed state.
final class RowEncoder {
	private final Gson gson;
	private final TypeAdapter<JsonElement> json;
	private final boolean compact;
	private final RowWriter text = new RowWriter();
	private final Map<String, Position> positions = new HashMap<>();
	private final List<Position> moved = new ArrayList<>();
	private int plain;
	private boolean microphone, pendingMicrophone;

	boolean hasMicrophone() { return microphone; }

	private static final class Position {
		long x, y, nextX, nextY;
		boolean pending;
	}

	RowEncoder(Gson gson, boolean compact) {
		this.gson = gson;
		this.json = gson.getAdapter(JsonElement.class);
		this.compact = compact;
	}

	static boolean compacts(JsonObject header) { return header.has("osrs") && header.get("osrs").isJsonObject(); }

	byte[] encode(JsonObject record) {
		for (var p : moved) p.pending = false;
		moved.clear();
		var type = record.get("type");
		pendingMicrophone = type != null && type.isJsonPrimitive() && RowTypes.MICROPHONE.equals(type.getAsString());
		var payload = record.get("payload");
		if (!compact || type == null || !type.isJsonPrimitive() || !RowTypes.MOTION.equals(type.getAsString())
			|| payload == null || !payload.isJsonObject() || !payload.getAsJsonObject().has("samples")
			|| !payload.getAsJsonObject().get("samples").isJsonArray()) {
			byte[] row = text.line(gson, record);
			plain = row.length;
			return row;
		}

		plain = 0;
		try {
			JsonWriter writer = text.begin(gson);
			writeObject(writer, record, false);
			byte[] row = text.finish();
			plain += row.length;
			return row;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	int plain() { return plain; }

	void kept() {
		microphone |= pendingMicrophone;
		for (var p : moved) {
			p.x = p.nextX;
			p.y = p.nextY;
			p.pending = false;
		}
		moved.clear();
	}

	private void writeObject(JsonWriter writer, JsonObject object, boolean payload) throws IOException {
		writer.beginObject();
		for (var member : object.entrySet()) {
			var key = member.getKey();
			var value = member.getValue();
			writer.name(key);
			if (!payload && "payload".equals(key)) { writeObject(writer, value.getAsJsonObject(), true); }
			else if (payload && "samples".equals(key)) {
				writer.beginArray();
				for (var sample : value.getAsJsonArray()) writeSample(writer, sample);
				writer.endArray();
			} else { json.write(writer, value); }
		}
		writer.endObject();
	}

	private void writeSample(JsonWriter writer, JsonElement element) throws IOException {
		JsonArray sample = element.isJsonArray() ? element.getAsJsonArray() : null;
		if (sample == null || sample.size() < 3 || !isString(sample.get(0)) || !isNumber(sample.get(1)) || !isNumber(sample.get(2))) {
			json.write(writer, element);
			return;
		}
		var id = sample.get(0).getAsString();
		Position p = positions.computeIfAbsent(id, ignored -> new Position());
		long x = Math.round(sample.get(1).getAsDouble()*1000.0);
		long y = Math.round(sample.get(2).getAsDouble()*1000.0);

		writer.beginArray().value(id);
		writeCoordinate(writer, sample.get(1), x, x - (p.pending ? p.nextX : p.x));
		writeCoordinate(writer, sample.get(2), y, y - (p.pending ? p.nextY : p.y));
		for (int i = 3; i < sample.size(); i++) json.write(writer, sample.get(i));
		writer.endArray();
		if (!p.pending) moved.add(p);
		p.pending = true;
		p.nextX = x;
		p.nextY = y;
	}

	private void writeCoordinate(JsonWriter writer, JsonElement original, long milli, long delta) throws IOException {
		String value = Long.toString(delta);
		writer.jsonValue(value);
		plain += coordinateLength(original, milli) - value.length();
	}

	// Budget the expanded number using the spelling a reader will reconstruct.
	private static int coordinateLength(JsonElement original, long milli) {
		var number = original.getAsNumber();
		if (number instanceof Double && milli > 0 && milli < 10_000_000_000L && number.doubleValue() == milli/1000.0) {
			int digits = 1;
			for (long whole = milli/1000; whole >= 10; whole /= 10) digits++;
			return digits + 1 + (milli % 10 != 0 ? 3 : milli % 100 != 0 ? 2 : 1);
		}
		return number.toString().length();
	}

	private static boolean isString(JsonElement e) { return e.isJsonPrimitive() && e.getAsJsonPrimitive().isString(); }

	private static boolean isNumber(JsonElement e) { return e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber(); }
}
