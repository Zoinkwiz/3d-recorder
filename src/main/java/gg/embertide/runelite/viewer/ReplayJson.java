package gg.embertide.runelite.viewer;

import com.google.gson.JsonElement;

/** Strict field checks for optional events. Reject quoted numbers and fractional indices. */
final class ReplayJson {
	private ReplayJson() {}

	static String actorId(JsonElement e) {
		if (!text(e)) return null;
		String id = e.getAsString();
		return id.isEmpty() || id.length() > 256 ? null : id;
	}

	static boolean numeric(JsonElement e) { return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber(); }
	static boolean text(JsonElement e) { return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString(); }

	static double number(JsonElement value) {
		double n = numeric(value) ? value.getAsDouble() : Double.NaN;
		return Double.isFinite(n) ? n : Double.NaN;
	}

	static int unsigned(JsonElement value, int max) {
		double n = number(value);
		return n >= 0 && n <= max && n == Math.rint(n) ? (int) n : -1;
	}

	static int u16(JsonElement value) { return unsigned(value, 65535); }
}
