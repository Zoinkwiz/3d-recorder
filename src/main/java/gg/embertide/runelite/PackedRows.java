package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.io.*;
import java.util.*;
import java.util.zip.*;

final class PackedRows {
	static final class Chunk {
		final int rows;
		private final byte[] data;
		private final boolean compressed;

		Chunk(byte[] data, int rows, boolean compressed) {
			this.data = data;
			this.rows = rows;
			this.compressed = compressed;
		}

		void writeTo(OutputStream out) throws IOException {
			if (!compressed) {
				out.write(data);
				return;
			}
			try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(data))) {
				in.transferTo(out);
			}
		}
	}
	final RowEncoder encoder;
	final List<Chunk> chunks = new ArrayList<>();
	int rows;
	long plain;
	boolean oversize;

	PackedRows(RowEncoder encoder) { this.encoder = encoder; }

	int append(List<byte[]> batch, JsonObject row) {
		batch.add(encoder.encode(row));
		oversize |= encoder.raw() && encoder.plain() > RawFrames.MAX_FRAME + 1;
		encoder.kept();
		return encoder.plain();
	}

	void add(List<byte[]> lines, long plain) {
		if (lines.isEmpty()) return;
		var bytes = new ByteArrayOutputStream();
		var fast = new Deflater(Deflater.BEST_SPEED);
		try (DeflaterOutputStream out = new DeflaterOutputStream(bytes, fast, 8192)) {
			for (byte[] line : lines) out.write(line);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		} finally {
			fast.end();
		}
		chunks.add(new Chunk(bytes.toByteArray(), lines.size(), true));
		rows += lines.size();
		this.plain += plain;
	}
}
