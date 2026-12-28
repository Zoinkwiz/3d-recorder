package gg.embertide.runelite;

import com.google.gson.*;
import java.time.Instant;
import java.time.format.DateTimeParseException;

// The first binary row carries the original ID and UTC timestamp. Subsequent
// rows can store just the serial increment and clock error relative to elapsed_s.
final class MotionClock {
	private static final class Anchor {
		String prefix, second;
		int serial, nanos;
		long ticks, seconds;
	}

	private Anchor last = new Anchor(), next = new Anchor();
	private boolean pending;
	private int increment, correction;

	int increment() { return increment; }
	int correction() { return correction; }

	void discard() {
		pending = false;
		increment = 0;
	}

	void kept() {
		if (!pending) return;
		Anchor old = last;
		last = next;
		next = old;
		discard();
	}

	int tickDelta() { return (int) (next.ticks - last.ticks); }

	boolean stage(JsonObject row) {
		next.prefix = null;
		next.second = null;
		var id = row.get("id");
		var ts = row.get("ts");
		var elapsed = row.get("elapsed_s");
		if (!string(id) || !string(ts) || elapsed == null || !elapsed.isJsonPrimitive()
			|| !elapsed.getAsJsonPrimitive().isNumber()) return false;
		String name = id.getAsString(), time = ts.getAsString();
		int at = name.lastIndexOf(":r") + 2;
		if (at <= 1 || at > 96 || at >= name.length() || name.length() - at > 10 || name.charAt(at) == '0') return false;
		for (int i = at; i < name.length(); i++) if (name.charAt(i) < '0' || name.charAt(i) > '9') return false;
		double t = elapsed.getAsDouble();
		if (!(t >= 0 && t <= 10800)) return false;
		next.ticks = Math.round(t * 10000);
		if (t != next.ticks / 10000.0) return false;
		try {
			next.serial = Integer.parseInt(name, at, name.length(), 10);
			if (!timestamp(time)) return false;
		} catch (NumberFormatException | DateTimeParseException malformed) {
			return false;
		}
		if (last.prefix == null || last.prefix.length() != at || !name.startsWith(last.prefix)) {
			// Only compact unescaped ASCII IDs, so the budget adjustment is exact.
			for (int i = 0; i < at; i++) {
				char c = name.charAt(i);
				if (c < 33 || c > 126 || "\"\\<>&='".indexOf(c) >= 0) return false;
			}
			next.prefix = name.substring(0, at);
			pending = true;
			return true;
		}
		next.prefix = last.prefix;
		pending = true;
		long residual = (next.seconds - last.seconds) * 1_000_000_000L + next.nanos - last.nanos - (next.ticks - last.ticks) * 100_000L;
		if (next.serial <= last.serial || next.ticks < last.ticks || Math.abs(next.seconds - last.seconds) > 10801 || residual != (int) residual) return true;
		increment = next.serial - last.serial;
		correction = (int) residual;
		return true;
	}

	int jsonLength(JsonObject row) {
		long ticks = next.ticks;
		int digits = ticks >= 10
			? JsonLengths.digits((int) (ticks / 10000)) + 2
				+ (ticks % 10 != 0 ? 3 : ticks % 100 != 0 ? 2 : ticks % 1000 != 0 ? 1 : 0)
			: Double.toString(ticks / 10000.0).length();
		return row.get("id").getAsString().length() + row.get("ts").getAsString().length() + digits;
	}

	private static boolean string(JsonElement element) {
		return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
	}

	// Instant.toString uses groups of three fractional digits. Share the parsed
	// second across all rows in it, while preserving sub-millisecond precision.
	private boolean timestamp(String time) {
		int n = time.length();
		if ((n != 20 && n != 24 && n != 27 && n != 30) || time.charAt(n - 1) != 'Z') return false;
		if (last.prefix != null && last.second != null && time.startsWith(last.second)) {
			next.second = last.second;
			next.seconds = last.seconds;
		} else {
			next.second = time.substring(0, 19);
			String whole = next.second + "Z";
			Instant parsed = Instant.parse(whole);
			if (!parsed.toString().equals(whole)) return false;
			next.seconds = parsed.getEpochSecond();
		}
		next.nanos = 0;
		if (n == 20) return true;
		if (time.charAt(19) != '.') return false;
		for (int i = 20; i < n - 1; i++) {
			int digit = time.charAt(i) - '0';
			if (digit < 0 || digit > 9) return false;
			next.nanos = next.nanos * 10 + digit;
		}
		if (next.nanos % 1000 == 0) return false;
		for (int i = n; i < 30; i++) next.nanos *= 10;
		return true;
	}
}
