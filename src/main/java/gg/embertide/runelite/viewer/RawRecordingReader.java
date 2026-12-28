package gg.embertide.runelite.viewer;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import gg.embertide.runelite.JsonLengths;
import static gg.embertide.runelite.RowTypes.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.function.DoubleFunction;
import static gg.embertide.runelite.RawFrames.*;

/** Reads one decompressed E4D file. The caller owns the stream. */
public final class RawRecordingReader {
	private static final Instant FIRST = Instant.parse("0000-01-01T00:00:00Z");
	private static final Instant LAST = Instant.parse("9999-12-31T23:59:59.999999999Z");
	private static final TypeAdapter<JsonElement> PARSER = new Gson().getAdapter(JsonElement.class);
	private final InputStream input;
	private final MotionReader motion = new MotionReader();
	private byte[] buffer = new byte[4096];
	private int size, count, templateBytes;
	private long expanded;
	private JsonObject template;
	private String prefix;
	private int serial, ticks;
	private Instant timestamp;

	public RawRecordingReader(InputStream decompressed) throws IOException {
		input = new RecordingReader.LimitedInput(decompressed);
		readMagic(input);
	}

	static RawRecordingReader detect(BufferedInputStream in) throws IOException {
		return detected(in) ? new RawRecordingReader(in) : null;
	}

	/** Returns an independent, absolute-coordinate row, or null at a frame boundary at EOF. */
	public JsonObject next() throws IOException { return next(null, MAX_FRAME); }

	// Replay can consume samples directly without constructing arrays of Gson primitives.
	JsonObject next(DoubleFunction<MotionReader.Sink> replay, int limit) throws IOException {
		int tag = input.read();
		if (tag < 0 && count != 0) return null;
		int kind = tag & ~BOATS;
		if (tag != JSON && (count == 0 || kind != ANCHOR && kind != DELTA)) {
			throw new IOException("Unexpected E4D tag " + tag + " at frame " + (count + 1) + ".");
		}
		if (++count > 250_000) throw new IOException("Recording exceeds the reader budget.");
		size = readUnsigned(input);
		if (size <= 0 || size > limit) throw new IOException("Invalid E4D frame size.");
		if (size > buffer.length) buffer = new byte[size];
		if (input.readNBytes(buffer, 0, size) != size) throw new EOFException("Truncated E4D frame.");
		var body = new ByteArrayInputStream(buffer, 0, size);
		try {
			if (tag == JSON) {
				var row = json(body, size).getAsJsonObject();
				if (count == 1) {
					reject(!isType(row, HEADER) || !row.has("osrs") || !row.get("osrs").isJsonObject()
						|| row.getAsJsonObject("osrs").has("motion_xy"));
				} else if (isType(row, HEADER)) throw invalid();
				else if (isType(row, MOTION) && row.has("payload")) {
					JsonObject payload = row.getAsJsonObject("payload");
					reject(payload.has("samples") && !payload.get("samples").isJsonArray());
				}
				budget(size);
				return row;
			}

			if (kind == ANCHOR) anchor(body);
			else advance(body);
			var row = replay == null ? template.deepCopy() : template;
			var payload = row.getAsJsonObject("payload");
			reject(timestamp.isBefore(FIRST) || timestamp.isAfter(LAST));
			double elapsed = ticks / 10000.0;
			row.addProperty("elapsed_s", elapsed);
			if (replay == null) {
				row.addProperty("id", prefix + serial);
				row.addProperty("ts", timestamp.toString());
			}
			// Instant uses a fraction of 0, 3, 6 or 9 digits. Avoid formatting UTC strings for replay.
			int nanos = timestamp.getNano();
			int timeBytes = nanos == 0 ? 20 : nanos % 1_000_000 == 0 ? 24 : nanos % 1000 == 0 ? 27 : 30;
			int bytes = templateBytes + prefix.length() + JsonLengths.digits(serial)
				+ timeBytes + Double.toString(elapsed).length();
			if ((tag & BOATS) != 0) {
				int length = readUnsigned(body);
				payload.add("boats", json(body, length).getAsJsonArray());
				bytes += length + 9; // ,"boats":
			} else payload.remove("boats");
			var packet = ByteBuffer.wrap(buffer, size - body.available(), body.available());
			MotionReader.Sink sink = replay == null ? MotionReader.array(payload.getAsJsonArray("samples")) : replay.apply(elapsed);
			budget(bytes + motion.decode(packet, sink));
			return row;
		} catch (RuntimeException e) {
			throw new IOException("Invalid E4D frame " + count + ".", e);
		}
	}

	private void anchor(ByteArrayInputStream body) throws IOException {
		int length = readUnsigned(body);
		template = json(body, length).getAsJsonObject();
		reject(!isType(template, MOTION) || !template.has("payload"));
		var payload = template.getAsJsonObject("payload");
		reject(payload.has("boats") || !payload.has("samples") || payload.getAsJsonArray("samples").size() != 0);

		String id = string(template.get("id"));
		int start = id.lastIndexOf(":r") + 2;
		reject(start < 2 || start > 96 || start >= id.length() || id.length() - start > 10);
		prefix = id.substring(0, start);
		for (int i = 0; i < prefix.length(); i++) {
			char c = prefix.charAt(i);
			reject(c < 33 || c > 126 || "\"\\<>&='".indexOf(c) >= 0);
		}
		serial = Integer.parseInt(id, start, id.length(), 10);
		reject(serial <= 0 || !id.equals(prefix + serial));
		String time = string(template.get("ts"));
		timestamp = Instant.parse(time);
		reject(!timestamp.toString().equals(time));
		var elapsed = template.get("elapsed_s");
		reject(!ReplayJson.numeric(elapsed));
		double t = elapsed.getAsDouble();
		ticks = (int) Math.round(t * 10000);
		reject(t < 0 || t > 10800 || ticks / 10000.0 != t);
		// Count the template on every delta, replacing these values and the empty sample array.
		templateBytes = length - id.length() - time.length() - elapsed.getAsString().length() - 2;
	}

	private void advance(ByteArrayInputStream body) throws IOException {
		reject(template == null);
		int increment = readUnsigned(body), delta = readUnsigned(body), bits = readUnsigned(body);
		reject(increment <= 0 || increment > Integer.MAX_VALUE - serial || delta < 0 || delta > 108_000_000 - ticks);
		serial += increment;
		ticks += delta;
		timestamp = timestamp.plusNanos(delta * 100_000L + ((bits >>> 1) ^ -(bits & 1)));
	}

	private JsonElement json(ByteArrayInputStream body, int length) throws IOException {
		reject(length <= 0 || length > body.available());
		var bytes = ByteBuffer.wrap(buffer, size - body.available(), length);
		String text = StandardCharsets.UTF_8.newDecoder().decode(bytes).toString();
		reject(text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0);
		RecordingReader.depth(text);
		var reader = new JsonReader(new StringReader(text));
		JsonElement value = PARSER.read(reader);
		reject(reader.peek() != JsonToken.END_DOCUMENT || body.skip(length) != length);
		return value;
	}

	private void budget(int bytes) throws IOException {
		if (bytes > RecordingReader.MAX_LINE) throw new IOException("Expanded motion exceeds the line budget.");
		if ((expanded += bytes + 1) > RecordingReader.MAX_BYTES) {
			throw new IOException("Expanded recording exceeds 128 MiB.");
		}
	}

	private static String string(JsonElement e) throws IOException {
		reject(!ReplayJson.text(e));
		return e.getAsString();
	}

	private static boolean isType(JsonObject row, String type) {
		JsonElement value = row.get("type");
		return value != null && value.isJsonPrimitive() && type.equals(value.getAsString());
	}

	private static void reject(boolean condition) throws IOException {
		if (condition) throw invalid();
	}

	private static IOException invalid() { return new IOException("Invalid E4D recording frame."); }
}
