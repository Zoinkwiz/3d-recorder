package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipException;
import javax.swing.SwingUtilities;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.LinkBrowser;

public final class MccrFileRecorder implements Recorder
{
	/** Every Studio link the plugin opens; the tag names the plugin and nothing else. */
	public static final String STUDIO_URL = "https://embertide.gg/studio/?source=runelite";
	/** osrs.motion x and y as thousandths of a tile, each actor's first absolute and then its change. */
	public static final String MOTION_XY = "delta-milli";
	/** Embertide's recording file type; older parts in the folder end in .embertide or .mccr. */
	public static final String EXTENSION = ".e4d";
	// The desktop's 128 MiB archive also includes ingest checkpoints and links.
	static final int MAX_BYTES = 120 * 1024 * 1024;
	static final int END_RESERVE = 16 * 1024;
	// The desktop importer accepts 120,000 records plus a header.
	static final int MAX_RECORDS = 120_000;
	// Rows reach the partial file about once a second, so a crash leaves a readable prefix.
	static final long FLUSH_NANOS = 1_000_000_000L;
	private final Gson gson;
	private final Filepath directory;
	private final Supplier<String> stem;
	private final Executor worker;
	private final int capacity;
	// Rows not yet in the partial file: about a second's worth.
	private final List<PackedRows.Chunk> pending = new ArrayList<>();
	private int count;
	private Filepath sealed;
	private String name;
	private State state = State.IDLE;
	private String error = "";
	private int bytes;
	private boolean full;
	private CompletableFuture<Void> saving;
	private final Object io = new Object();
	private Filepath partial;
	private GZIPOutputStream out;
	private int written;
	private boolean finished;
	private boolean draining;
	private long drainedAt = System.nanoTime() - FLUSH_NANOS;
	private RowEncoder encoder;

	public MccrFileRecorder(Gson gson, Filepath directory, Supplier<String> stem, Executor worker)
	{
		this(gson, directory, stem, worker, MAX_BYTES);
	}

	MccrFileRecorder(Gson gson, Filepath directory, Supplier<String> stem, Executor worker, int capacity)
	{
		this.gson = gson;
		this.directory = directory;
		this.stem = stem;
		this.worker = worker;
		this.capacity = capacity;
	}

	@Override
	public synchronized State state() { return state; }

	@Override
	public synchronized String error() { return error; }

	public synchronized Filepath path() { return sealed; }

	@Override
	public synchronized boolean full() { return full; }

	@Override
	public synchronized CompletableFuture<Void> open(JsonObject header)
	{
		if (state != State.IDLE)
		{
			return CompletableFuture.failedFuture(new IllegalStateException("Recording already opened."));
		}
		// The supplier may read the local player's name: this stays on the client thread.
		name = stem.get() + "-" + UUID.randomUUID();
		sealed = directory.joinSegment(name + EXTENSION);
		state = State.READY;
		encoder = new RowEncoder(gson, RowEncoder.compacts(header));
		if (RowEncoder.compacts(header))
		{
			header = header.deepCopy();
			header.getAsJsonObject("osrs").addProperty("motion_xy", MOTION_XY);
		}
		if (!enqueue(header, false))
		{
			state = State.FAILED;
			error = "The recording header exceeds the size budget.";
			return CompletableFuture.failedFuture(new IOException(error));
		}
		return CompletableFuture.completedFuture(null);
	}

	@Override
	public synchronized boolean enqueue(JsonObject record, boolean control)
	{
		if (state != State.READY || (full && !control))
		{
			return false;
		}
		byte[] row = encoder.encode(record);
		// The budget counts rows as readers expand them, so the desktop's limit still holds.
		int plain = encoder.plain();
		if (bytes + plain > capacity - (control ? 0 : END_RESERVE)
			|| count >= MAX_RECORDS + (control ? 1 : 0))
		{
			full = true;
			return false;
		}
		pending.add(new PackedRows.Chunk(row, 1, false));
		count++;
		bytes += plain;
		encoder.kept();
		startDrain();
		return true;
	}

	/** Takes rows already encoded, as the first after the header; the disk work is the worker's. */
	@Override
	public synchronized boolean adopt(PackedRows packed)
	{
		if (state != State.READY || full || count != 1) { return false; }
		if (bytes + packed.plain > capacity - END_RESERVE || count + packed.rows > MAX_RECORDS)
		{
			full = true;
			return false;
		}
		pending.addAll(packed.chunks);
		count += packed.rows;
		bytes += (int) packed.plain;
		encoder = packed.encoder;
		startDrain();
		return true;
	}

	/** Has the worker write what is pending, at most about once a second. Called holding this. */
	private void startDrain()
	{
		if (!draining && System.nanoTime() - drainedAt >= FLUSH_NANOS)
		{
			draining = true;
			drainedAt = System.nanoTime();
			try
			{
				worker.execute(this::drain);
			}
			catch (RuntimeException e)
			{
				draining = false;
			}
		}
	}

	private void drain()
	{
		synchronized (io)
		{
			try
			{
				if (state() == State.READY) writePending();
			}
			catch (IOException | RuntimeException failed)
			{
				// Close before a concurrent finish can install the replacement.
				closeStream();
			}
			finally
			{
				synchronized (this) { draining = false; }
			}
		}
	}

	/** Appends the rows not yet on disk and sync-flushes them. Called holding io. */
	private void writePending() throws IOException
	{
		// Snapshot the flag with the rows. The mic can start after open, or arrive in a packed clip.
		List<PackedRows.Chunk> chunks;
		boolean protect;
		synchronized (this)
		{
			chunks = new ArrayList<>(pending);
			protect = encoder.hasMicrophone() && !name.startsWith("mic-");
			if (protect)
			{
				sealed = directory.joinSegment("mic-" + name + EXTENSION);
				name = "mic-" + name;
			}
		}
		// Legacy Studio may already hold the partial open. A rename lets that handle
		// keep reading. Rebuild its game-only prefix on a fresh file before adding voice.
		Filepath promoted = protect && partial != null ? directory.joinSegment("mic-" + partial.getFileName()) : null;
		if (protect) closeStream();
		if (out == null)
		{
			Filepath broken = partial;
			int kept = written;
			openPartial(promoted);
			if (broken != null)
			{
				try
				{
					copyRows(broken);
				}
				catch (IOException | RuntimeException e)
				{
					closeStream();
					Filepath failed = partial;
					partial = broken;
					written = kept;
					try { failed.deleteIfExists(); }
					catch (IOException | RuntimeException cleanup) { e.addSuppressed(cleanup); }
					throw e;
				}
			}
		}
		int rows = 0;
		for (PackedRows.Chunk chunk : chunks)
		{
			chunk.writeTo(out);
			rows += chunk.rows;
		}
		out.flush();
		written += rows;
		synchronized (this)
		{
			pending.subList(0, chunks.size()).clear();
		}
	}

	private void openPartial(Filepath promoted) throws IOException
	{
		directory.createDirectories();
		Filepath fresh = promoted != null ? promoted : directory.joinSegment(name + "-" + UUID.randomUUID() + EXTENSION + ".partial");
		out = new GZIPOutputStream(new BufferedOutputStream(
			fresh.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), 64 * 1024), 64 * 1024, true);
		partial = fresh;
	}

	/** Copies the rows already flushed to a broken partial file into the new one, then deletes it. */
	private void copyRows(Filepath broken) throws IOException
	{
		int want = written;
		written = 0;
		ByteArrayOutputStream line = new ByteArrayOutputStream();
		byte[] buffer = new byte[64 * 1024];
		try (InputStream file = broken.openInputStream(); InputStream in = new GZIPInputStream(file, 64 * 1024))
		{
			int read;
			while (written < want && (read = in.read(buffer)) > 0)
			{
				int from = 0;
				for (int i = 0; i < read && written < want; i++)
				{
					if (buffer[i] == '\n')
					{
						line.write(buffer, from, i + 1 - from);
						line.writeTo(out);
						line.reset();
						written++;
						from = i + 1;
					}
				}
				if (written < want)
				{
					line.write(buffer, from, read - from);
				}
			}
		}
		catch (EOFException | ZipException cutOff)
		{
			// Keep every whole row before the damage.
		}
		if (written != want && name.startsWith("mic-"))
		{
			throw new EOFException("Could not recover all recorded rows before the microphone track.");
		}
		out.flush();
		broken.deleteIfExists();
	}

	/** Test only: closes the stream as a failed write would. */
	void dropStream()
	{
		synchronized (io)
		{
			closeStream();
		}
	}

	private void closeStream()
	{
		if (out != null)
		{
			try { out.close(); }
			catch (IOException ignored) { }
			out = null;
		}
	}

	@Override
	public synchronized CompletableFuture<Void> finish()
	{
		if (state == State.COMPLETE || state == State.IDLE)
		{
			return CompletableFuture.completedFuture(null);
		}
		if (state == State.FINISHING)
		{
			return saving;
		}
		state = State.FINISHING;
		error = "";
		saving = new CompletableFuture<>();
		try
		{
			worker.execute(this::write);
		}
		catch (RuntimeException e)
		{
			failed(e);
		}
		return saving;
	}

	private void write()
	{
		synchronized (io)
		{
			try
			{
				if (!finished)
				{
					writePending();
					// The gzip trailer: a finished part is a whole gzip file.
					out.finish();
					out.close();
					out = null;
					finished = true;
				}
				// No ATOMIC_MOVE: on some platforms it silently replaces the destination.
				partial.moveTo(sealed);
				partial = null;
				finished = false;
				written = 0;
				synchronized (this)
				{
					state = State.COMPLETE;
				}
				saving.complete(null);
			}
			catch (IOException | RuntimeException e)
			{
				closeStream();
				failed(e);
			}
		}
	}

	private synchronized void failed(Exception e)
	{
		state = State.FAILED;
		error = "Could not save the recording: " + e.getMessage();
		saving.completeExceptionally(e);
	}

	public void discard()
	{
		synchronized (io)
		{
			synchronized (this)
			{
				if (state != State.FAILED)
				{
					throw new IllegalStateException("Only a failed save can be discarded.");
				}
				pending.clear();
				state = State.COMPLETE;
			}
			closeStream();
			if (partial != null)
			{
				try { partial.deleteIfExists(); }
				catch (IOException | RuntimeException ignored) { }
				partial = null;
			}
			finished = false;
			written = 0;
		}
	}

	@Override
	public CompletableFuture<Void> openStudio()
	{
		if (state() != State.COMPLETE)
		{
			return CompletableFuture.failedFuture(new IOException("Save the recording before opening Studio."));
		}
		SwingUtilities.invokeLater(() -> LinkBrowser.browse(STUDIO_URL));
		return CompletableFuture.completedFuture(null);
	}
}
