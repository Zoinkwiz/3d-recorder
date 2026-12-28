package gg.embertide.runelite;

import com.google.gson.JsonArray;
import com.google.gson.JsonPrimitive;

// Ground deltas, empty tiles, planes and animation frames repeat across rows.
// JsonPrimitive is immutable, so queued rows can share these small values.
final class RowNumbers {
	private static final JsonPrimitive[] SMALL = new JsonPrimitive[256];
	static {
		for (int i = 0; i < SMALL.length; i++) SMALL[i] = new JsonPrimitive(i - 128);
	}

	private RowNumbers() {}

	static JsonPrimitive of(int value) {
		return value >= -128 && value <= 127 ? SMALL[value + 128] : new JsonPrimitive(value);
	}

	static JsonArray ints(int... values) {
		if (values == null) return new JsonArray();
		var list = new JsonArray(values.length);
		for (int value : values) list.add(value);
		return list;
	}
}
