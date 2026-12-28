package gg.embertide.runelite;

import com.google.gson.*;
import com.google.gson.stream.JsonWriter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class RowWriter extends Writer {
	private static final int START = 8192;
	private static final int KEEP = 1 << 18;
	private byte[] buffer = new byte[START];
	private int count;
	private Gson configured;
	private boolean compact;

	// Gson still handles structure, string escaping, nulls and non-integer numbers.
	// Avoid a temporary decimal string for each individual tile, height and pose field.
	private final class Numbers extends JsonWriter {
		Numbers() { super(RowWriter.this); }

		@Override
		public JsonWriter value(Number value) throws IOException {
			if (!(value instanceof Integer)) return super.value(value);
			// Have JsonWriter emit the key and separators, then supply the raw value here.
			super.jsonValue("");
			int n = value.intValue(), width = JsonLengths.digits(n);
			room(width);
			if (n < 0) buffer[count] = '-';
			count += width;
			int at = count;
			if (n > 0) n = -n; // Keep MIN_VALUE representable.
			do {
				buffer[--at] = (byte) ('0' - n % 10);
				n /= 10;
			} while (n != 0);
			return this;
		}
	}

	private void render(Gson gson, JsonElement row) {
		count = 0;
		if (configured != gson) {
			// RuneLite's Gson has no formatting accessor. Check once for indentation
			// or a non-executable prefix and leave those modes entirely to Gson.
			var probe = new JsonObject();
			probe.addProperty("n", 0);
			compact = "{\"n\":0}".equals(gson.toJson(probe));
			configured = gson;
		}
		if (compact) gson.toJson(row, new Numbers());
		else gson.toJson(row, this);
	}

	synchronized byte[] line(Gson gson, JsonElement row) {
		render(gson, row);
		write('\n');
		return bytes(false, false);
	}

	// A checkpoint compressor consumes each line immediately, without a queued copy.
	int writeLine(Gson gson, JsonElement row, OutputStream out) throws IOException {
		render(gson, row);
		write('\n');
		out.write(buffer, 0, count);
		trim();
		return count;
	}

	byte[] json(Gson gson, JsonElement row, boolean header) {
		render(gson, row);
		return bytes(true, header);
	}

	int blob(Gson gson, JsonElement row, RawFrames.Buffer frame) {
		render(gson, row);
		frame.put(count);
		frame.write(buffer, 0, count);
		trim();
		return count;
	}

	int length() { return count; }

	private byte[] bytes(boolean framed, boolean header) {
		// The queue owns the returned bytes, even when the next row reuses our buffer.
		byte[] bytes = framed ? RawFrames.jsonBuffer(count, header) : new byte[count];
		System.arraycopy(buffer, 0, bytes, bytes.length - count, count);
		trim();
		return bytes;
	}

	private void trim() {
		if (buffer.length > KEEP) buffer = new byte[START];
	}

	private void room(int more) {
		if (count + more > buffer.length) buffer = Arrays.copyOf(buffer, Math.max(buffer.length*2, count + more));
	}

	@Override
	public void write(int c) {
		if (c >= 128) {
			write(String.valueOf((char) c), 0, 1);
			return;
		}
		room(1);
		buffer[count++] = (byte) c;
	}

	@Override
	public void write(char[] chars, int offset, int length) {
		write(new String(chars, offset, length), 0, length);
	}

	@Override
	public void write(String text, int offset, int length) {
		room(length);
		int end = offset + length;
		for (int i = offset; i < end; i++) {
			char c = text.charAt(i);
			if (c >= 128) {
				// JsonWriter splits strings at escapes, never between a surrogate pair.
				byte[] utf8 = text.substring(i, end).getBytes(StandardCharsets.UTF_8);
				room(utf8.length);
				System.arraycopy(utf8, 0, buffer, count, utf8.length);
				count += utf8.length;
				return;
			}
			buffer[count++] = (byte) c;
		}
	}

	@Override
	public void flush() {
	}

	@Override
	public void close() {
	}
}
