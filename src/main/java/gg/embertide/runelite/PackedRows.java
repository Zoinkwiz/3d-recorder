package gg.embertide.runelite;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Encoded rows held in memory, compressed a batch at a time: a crowd's rows take a hundredth of what they do as JSON
 * objects. The encoder that wrote them goes with them, since the next row's motion follows on from the last.
 */
final class PackedRows
{
	/** Whole rows, compressed or as they are. */
	static final class Chunk
	{
		final int rows;
		private final byte[] data;
		private final boolean compressed;

		Chunk(byte[] data, int rows, boolean compressed)
		{
			this.data = data;
			this.rows = rows;
			this.compressed = compressed;
		}

		void writeTo(OutputStream out) throws IOException
		{
			if (!compressed)
			{
				out.write(data);
				return;
			}
			try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(data)))
			{
				in.transferTo(out);
			}
		}
	}

	final RowEncoder encoder;
	final List<Chunk> chunks = new ArrayList<>();
	int rows;
	/** The rows' length as readers expand them, which a file's budget counts. */
	long plain;

	PackedRows(RowEncoder encoder)
	{
		this.encoder = encoder;
	}

	void add(List<byte[]> lines, long plain)
	{
		if (lines.isEmpty()) { return; }
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		Deflater fast = new Deflater(Deflater.BEST_SPEED);
		try (DeflaterOutputStream out = new DeflaterOutputStream(bytes, fast, 8192))
		{
			for (byte[] line : lines) { out.write(line); }
		}
		catch (IOException e)
		{
			throw new IllegalStateException(e);
		}
		finally
		{
			fast.end();
		}
		chunks.add(new Chunk(bytes.toByteArray(), lines.size(), true));
		rows += lines.size();
		this.plain += plain;
	}
}
