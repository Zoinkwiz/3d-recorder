package gg.embertide.runelite;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// File-local history. Only the eight-field actor samples enter the binary stream.
// Boats, row metadata and extensions stay in JSON. See docs/recording-format.md.
public final class BinaryMotion {
	public static final int MAX_SAMPLES = 16_384, MAX_ACTORS = 65_536, MAX_ID_BYTES = 128;
	private final Gson gson;
	final RawFrames.Buffer bytes = new RawFrames.Buffer();
	private final Map<String, Actor> actors = new HashMap<>();
	private final List<Actor> touched = new ArrayList<>();
	private int plain;

	BinaryMotion(Gson gson) { this.gson = gson; }

	private static final class Actor {
		final String id;
		final int index, quotedBytes;
		// Previous seven fields (including dx and dy), followed by absolute x and y.
		int[] current = new int[9], staged = new int[9];
		boolean committed, pending;

		Actor(String id, int index, int quotedBytes) {
			this.id = id;
			this.index = index;
			this.quotedBytes = quotedBytes;
		}
	}

	// A rejected row must leave neither a new actor number nor a changed position.
	void discard() {
		for (int i = 0; i < touched.size(); i++) {
			Actor actor = touched.get(i);
			if (!actor.committed) actors.remove(actor.id);
			actor.pending = false;
		}
		touched.clear();
	}

	void kept() {
		for (int i = 0; i < touched.size(); i++) {
			Actor actor = touched.get(i);
			int[] old = actor.current;
			actor.current = actor.staged;
			actor.staged = old;
			actor.pending = false;
			actor.committed = true;
		}
		touched.clear();
	}

	int plain() { return plain; }

	// Unsupported batches fall back to one complete absolute JSON row.
	boolean pack(JsonArray samples) {
		if (samples.size() > MAX_SAMPLES) return false;
		bytes.put(samples.size());
		plain = 2 + Math.max(0, samples.size() - 1);
		for (int i = 0; i < samples.size(); i++) {
			JsonElement element = samples.get(i);
			if (!element.isJsonArray() || !sample(element.getAsJsonArray())) {
				discard();
				return false;
			}
		}
		return true;
	}

	private boolean sample(JsonArray sample) {
		if (sample.size() != 8 || !sample.get(0).isJsonPrimitive() || !sample.get(0).getAsJsonPrimitive().isString()) return false;
		String id = sample.get(0).getAsString();
		Actor actor = actors.get(id);
		if (actor == null) {
			if (actors.size() >= MAX_ACTORS || id.isEmpty() || id.length() > MAX_ID_BYTES) return false;
			byte[] name = id.getBytes(StandardCharsets.UTF_8);
			if (name.length > MAX_ID_BYTES || !id.equals(new String(name, StandardCharsets.UTF_8))) return false;
			actor = new Actor(id, actors.size() + 1, gson.toJson(id).getBytes(StandardCharsets.UTF_8).length);
			actors.put(id, actor);
			bytes.put(0);
			bytes.put(name.length);
			bytes.writeBytes(name);
		} else bytes.put(actor.index);

		// A second sample of one actor in the same row builds on the first.
		int[] previous = actor.pending ? actor.staged : actor.current;
		if (!actor.pending) {
			actor.pending = true;
			touched.add(actor);
		}
		int[] state = actor.staged;
		plain += actor.quotedBytes + 9; // Two brackets and seven commas.
		int at = bytes.size(), mask = 0;
		bytes.put(0);
		for (int k = 0; k < 7; k++) {
			JsonElement element = sample.get(k + 1);
			if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return false;
			Number n = element.getAsNumber();
			long value;
			if (k < 2) {
				double x = n.doubleValue();
				long milli = Math.round(x * 1000);
				if (milli != (int) milli || x != milli / 1000.0) return false;
				// Readers emit doubles even when the input JSON used an integer coordinate.
				plain += JsonLengths.coordinateLength((int) milli);
				value = milli - previous[k + 7];
				state[k + 7] = (int) milli;
			} else {
				value = n.intValue();
				if (!(n instanceof Integer) && n.doubleValue() != value) return false;
				plain += JsonLengths.digits((int) value);
			}
			long change = value - previous[k];
			if (value != (int) value || change != (int) change) return false;
			if (change != 0) {
				mask |= 1 << k;
				bytes.put(((int) change << 1) ^ ((int) change >> 31));
			}
			state[k] = (int) value;
		}
		bytes.mask(at, mask);
		return true;
	}
}
