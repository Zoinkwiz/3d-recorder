package gg.embertide.runelite;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Predicate;

// Framing inside gzip. A row is one tag, a canonical unsigned length and that many bytes.
public final class RawFrames {
	public static final int MAX_FRAME = 2 * 1024 * 1024;
	private static final byte[] MAGIC = {'E', '4', 'D', 1};
	public static final int JSON = 0, ANCHOR = 1, DELTA = 2, BOATS = 4;

	private RawFrames() {}

	public static int readUnsigned(InputStream in) throws IOException {
		int n = 0;
		for (int shift = 0; ; shift += 7) {
			int b = in.read();
			if (b < 0) throw new EOFException("Truncated E4D integer.");
			if ((shift == 28 && b > 15) || (shift > 0 && b == 0)) throw new IOException("Invalid E4D integer.");
			n |= (b & 127) << shift;
			if (b < 128) return n;
		}
	}

	private static int width(int n) {
		return n < 128 ? 1 : n < 16384 ? 2 : n < 2097152 ? 3 : n < 268435456 ? 4 : 5;
	}

	private static int put(byte[] buffer, int at, int n) {
		while ((n & ~127) != 0) {
			buffer[at++] = (byte) (n | 128);
			n >>>= 7;
		}
		buffer[at++] = (byte) n;
		return at;
	}

	static byte[] jsonBuffer(int length, boolean header) {
		int at = header ? MAGIC.length : 0;
		byte[] bytes = new byte[at + 1 + width(length) + length];
		if (header) System.arraycopy(MAGIC, 0, bytes, 0, at);
		put(bytes, at + 1, length);
		return bytes;
	}

	static final class Buffer extends ByteArrayOutputStream {
		// Leave space for the longest possible frame prefix, then copy only the used bytes.
		private static final int PREFIX = 5;
		void start() { count = PREFIX; }
		boolean oversize() { return count - PREFIX > MAX_FRAME; }

		void put(int n) {
			if (count + 5 > buf.length) buf = Arrays.copyOf(buf, buf.length * 2);
			if ((n & ~127) == 0) buf[count++] = (byte) n;
			else count = RawFrames.put(buf, count, n);
		}

		void mask(int at, int mask) { buf[at] = (byte) mask; }

		byte[] finish(int tag) {
			int length = count - PREFIX, start = PREFIX - 1 - width(length);
			buf[start] = (byte) tag;
			RawFrames.put(buf, start + 1, length);
			return Arrays.copyOfRange(buf, start, count);
		}
	}

	public static boolean detected(BufferedInputStream in) throws IOException {
		in.mark(1);
		int first = in.read();
		in.reset();
		return first == MAGIC[0];
	}

	public static void readMagic(InputStream in) throws IOException {
		for (byte b : MAGIC) {
			if (in.read() != (b & 255)) throw new IOException("Unsupported E4D file or version.");
		}
	}

	// Consent filters can remove whole JSON frames. Motion references only other motion frames.
	// A null output scans for the first match. Legacy input remains at its first byte.
	static boolean filter(BufferedInputStream in, OutputStream out, Predicate<String> omit) throws IOException {
		if (!detected(in)) return false;
		copy(in, out, -1, omit);
		return true;
	}

	// Copy exactly the flushed prefix, even if the failed batch also wrote some bytes.
	static void copyPrefix(InputStream in, OutputStream out, int rows) throws IOException {
		if (rows > 0) copy(in, out, rows, null);
	}

	private static void copy(InputStream in, OutputStream out, int rows, Predicate<String> omit) throws IOException {
		readMagic(in);
		if (out != null) out.write(MAGIC);
		byte[] prefix = new byte[5], data = new byte[8192];
		long total = 0;
		for (int i = 0; i != rows; i++) {
			int tag = in.read();
			if (tag < 0) {
				if (rows < 0 && i > 0) return;
				throw new EOFException("Missing E4D frame.");
			}
			int kind = tag & ~BOATS;
			if (tag != JSON && (i == 0 || kind != ANCHOR && kind != DELTA)) throw new IOException("Invalid E4D tag.");
			int size = readUnsigned(in);
			if (size < 1 || size > MAX_FRAME) throw new IOException("Invalid E4D frame length.");
			if (i >= 250_000 || (total += size) > 128L * 1024 * 1024) throw new IOException("Recording exceeds the reader budget.");
			if (size > data.length) data = new byte[size];
			if (in.readNBytes(data, 0, size) != size) throw new EOFException("Truncated E4D frame.");
			if (omit != null && tag == JSON && omit.test(new String(data, 0, size, StandardCharsets.UTF_8))) {
				if (out == null) return;
				continue;
			}
			if (out != null) {
				out.write(tag);
				out.write(prefix, 0, put(prefix, 0, size));
				out.write(data, 0, size);
			}
		}
	}
}
