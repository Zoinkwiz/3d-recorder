package gg.embertide.runelite.viewer;

import com.google.gson.*;
import static gg.embertide.runelite.BinaryMotion.*;
import gg.embertide.runelite.JsonLengths;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

// One per recording, including across scene changes. Array fallbacks have their
// own delta-milli history and never change the binary actor dictionary.
final class MotionReader {
	private static final Base64.Encoder BASE64 = Base64.getEncoder().withoutPadding();

	interface Sink {
		void sample(String id, double x, double y, int plane, int orientation, int animation, int frame, int pose) throws IOException;
	}

	private static final class State {
		final String id;
		final int quoted;
		final int[] values = new int[7];
		int x, y;

		State(String id) {
			this.id = id;
			quoted = new JsonPrimitive(id).toString().getBytes(StandardCharsets.UTF_8).length;
		}
	}

	private final List<State> actors = new ArrayList<>();
	private final Set<String> names = new HashSet<>();
	private final Map<String, long[]> positions = new HashMap<>();

	long[] coordinates(String id, double dx, double dy) throws IOException {
		if (id.length() > 256 || positions.size() >= MAX_ACTORS && !positions.containsKey(id)) {
			throw new IOException("Invalid compact motion actor");
		}
		if (dx != Math.rint(dx) || dy != Math.rint(dy) || Math.abs(dx) > 200_000_000 || Math.abs(dy) > 200_000_000) {
			throw new IOException("Invalid compact motion coordinates");
		}
		long[] xy = positions.computeIfAbsent(id, ignored -> new long[2]);
		xy[0] += (long) dx;
		xy[1] += (long) dy;
		return xy;
	}

	// Returns the extra bytes required by the expanded JSON array. Decode directly
	// into replay samples so a packed row never needs a second Gson tree to play.
	int decode(JsonElement samples, Sink sink) throws IOException {
		reject(!ReplayJson.text(samples));
		String text = samples.getAsString();
		byte[] data;
		try {
			data = Base64.getDecoder().decode(text);
		} catch (IllegalArgumentException e) {
			throw invalid();
		}
		reject(!BASE64.encodeToString(data).equals(text));
		return Math.max(0, decode(ByteBuffer.wrap(data), sink) - text.length() - 2);
	}

	int decode(ByteBuffer input, Sink sink) throws IOException {
		int count = number(input);
		reject(count < 0 || count > MAX_SAMPLES || count * 2 > input.remaining());
		int expanded = 2 + Math.max(0, count - 1);
		for (int i = 0; i < count; i++) {
			int index = number(input);
			reject(index < 0 || index > actors.size());
			State actor = index == 0 ? define(input) : actors.get(index - 1);
			int mask = octet(input);
			reject(mask >= 128);
			int[] v = actor.values;
			for (int j = 0; j < v.length; j++) {
				if ((mask & (1 << j)) != 0) {
					int bits = number(input);
					v[j] = plus(v[j], (bits >>> 1) ^ -(bits & 1));
				}
				if (j >= 2) expanded += JsonLengths.digits(v[j]);
			}
			actor.x = plus(actor.x, v[0]);
			actor.y = plus(actor.y, v[1]);
			expanded += 9 + actor.quoted + JsonLengths.coordinateLength(actor.x) + JsonLengths.coordinateLength(actor.y);
			if (expanded > RecordingReader.MAX_LINE) throw new IOException("Expanded motion exceeds the line budget.");
			sink.sample(actor.id, actor.x / 1000.0, actor.y / 1000.0, v[2], v[3], v[4], v[5], v[6]);
		}
		reject(input.hasRemaining());
		return expanded;
	}

	static Sink array(JsonArray plain) {
		return (id, x, y, plane, orientation, animation, frame, pose) -> {
			var a = new JsonArray();
			a.add(id);
			a.add(x);
			a.add(y);
			a.add(plane);
			a.add(orientation);
			a.add(animation);
			a.add(frame);
			a.add(pose);
			plain.add(a);
		};
	}

	private State define(ByteBuffer input) throws IOException {
		int size = number(input);
		reject(size < 1 || size > MAX_ID_BYTES || input.remaining() < size || actors.size() >= MAX_ACTORS);
		ByteBuffer name = input.slice();
		name.limit(size);
		String id = StandardCharsets.UTF_8.newDecoder().decode(name).toString();
		reject(!names.add(id));
		input.position(input.position() + size);
		State actor = new State(id);
		actors.add(actor);
		return actor;
	}

	private static int plus(int value, int change) throws IOException {
		long next = (long) value + change;
		reject(next != (int) next);
		return (int) next;
	}

	private static int octet(ByteBuffer input) throws IOException {
		reject(!input.hasRemaining());
		return input.get() & 255;
	}

	// Canonical unsigned LEB128. The fifth byte holds at most four bits.
	private static int number(ByteBuffer input) throws IOException {
		int value = 0;
		for (int shift = 0; shift <= 28; shift += 7) {
			int next = octet(input);
			reject(shift == 28 && next > 15 || shift != 0 && next == 0);
			value |= (next & 127) << shift;
			if (next < 128) return value;
		}
		throw invalid();
	}

	private static void reject(boolean condition) throws IOException {
		if (condition) throw invalid();
	}

	private static IOException invalid() { return new IOException("Invalid binary motion samples."); }
}
