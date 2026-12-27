package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * A recording kept in memory until something worth a clip happens. Each row the capture writes is held here; nothing
 * reaches the disk unless {@link #keep} hands the rows, the header first, to a file recorder, which then takes every
 * row after them too. A buffer never kept is dropped with everything in it.
 *
 * Rows are encoded and compressed by the worker a batch at a time. In a crowd they would otherwise fill much of
 * RuneLite's heap, and writing them all out as a clip is kept would freeze the game.
 */
final class ClipBuffer implements Recorder
{
	/** The most rows one buffer holds; past it the buffer refuses rows and its capture stops, to be started again. */
	static final int MAX_ROWS = 60_000;
	/** Rows that wait before the worker packs them: a second or two of play. */
	static final int BATCH = 64;
	/** Also flush busy scenes early, reducing how much a save must pack on the client thread. */
	private static final int BATCH_SAMPLES = 4096;

	private final Gson gson;
	private final Executor worker;
	/** Held while rows are packed, so batches stay in order; always taken before this buffer's own lock. */
	private final Object packing = new Object();
	/** Rows already packed. Guarded by packing. */
	private PackedRows packed;
	private JsonObject header;
	/** Rows not yet packed, oldest first. */
	private List<JsonObject> fresh = new ArrayList<>();
	private boolean packQueued;
	private int count, freshSamples;
	private final Consumer<JsonObject> watcher;
	private State state = State.IDLE;
	private Recorder file;

	/** `watcher` sees every row as it is written, the header excepted, on the client thread. */
	ClipBuffer(Consumer<JsonObject> watcher, Gson gson, Executor worker)
	{
		this.gson = gson;
		this.worker = worker;
		this.watcher = watcher;
	}

	@Override
	public synchronized State state() { return file != null ? file.state() : state; }

	@Override
	public synchronized String error() { return file != null ? file.error() : ""; }

	synchronized boolean kept() { return file != null; }

	/** The file it is kept in, or null. */
	synchronized Recorder file() { return file; }

	@Override
	public synchronized CompletableFuture<Void> open(JsonObject header)
	{
		if (state != State.IDLE)
		{
			return CompletableFuture.failedFuture(new IllegalStateException("Recording already opened."));
		}
		state = State.READY;
		this.header = header;
		count = 1;
		return CompletableFuture.completedFuture(null);
	}

	@Override
	public boolean enqueue(JsonObject record, boolean control)
	{
		Recorder to;
		boolean pack = false;
		synchronized (this)
		{
			to = file;
			if (to == null)
			{
				if (state != State.READY || (count >= MAX_ROWS && !control)) { return false; }
				fresh.add(record);
				count++;
				if (!packQueued) { freshSamples += motionSamples(record); }
				pack = !packQueued && (fresh.size() >= BATCH || freshSamples >= BATCH_SAMPLES);
				packQueued |= pack;
			}
		}
		if (to != null && !to.enqueue(record, control)) { return false; }
		if (pack) { startPacking(); }
		if (watcher != null) { watcher.accept(record); }
		return true;
	}

	private static int motionSamples(JsonObject record)
	{
		if (!record.has("type") || !record.get("type").isJsonPrimitive()
			|| !RowTypes.MOTION.equals(record.get("type").getAsString())
			|| !record.has("payload") || !record.get("payload").isJsonObject()) { return 0; }
		JsonObject payload = record.getAsJsonObject("payload");
		return payload.has("samples") && payload.get("samples").isJsonArray() ? payload.getAsJsonArray("samples").size() : 0;
	}

	private void startPacking()
	{
		try
		{
			worker.execute(this::pack);
		}
		catch (RuntimeException e)
		{
			// The worker is closing: the rows stay as they are, and the next one asks again.
			synchronized (this) { packQueued = false; }
		}
	}

	private void pack()
	{
		synchronized (packing)
		{
			List<JsonObject> batch;
			synchronized (this)
			{
				packQueued = false;
				if (file != null || state != State.READY) { return; }
				batch = fresh;
				freshSamples = 0;
				fresh = new ArrayList<>();
			}
			try
			{
				packBatch(batch);
			}
			catch (RuntimeException e)
			{
				// Rows are missing now, so this buffer cannot become a clip.
				synchronized (this) { state = State.FAILED; }
			}
		}
	}

	/** Called holding packing. */
	private void packBatch(List<JsonObject> batch)
	{
		if (packed == null) { packed = new PackedRows(new RowEncoder(gson, RowEncoder.compacts(header))); }
		List<byte[]> lines = new ArrayList<>(batch.size());
		long plain = 0;
		for (JsonObject row : batch)
		{
			lines.add(packed.encoder.encode(row));
			packed.encoder.kept();
			plain += packed.encoder.plain();
		}
		packed.add(lines, plain);
	}

	/**
	 * Writes what is held to `file`, `clip` added to the header, and sends it every row from now on. False when the
	 * buffer was never opened, is kept already, or the file refused a row.
	 */
	boolean keep(Recorder file, JsonObject clip)
	{
		synchronized (packing)
		{
			synchronized (this)
			{
				if (this.file != null || state != State.READY || header == null) { return false; }
				JsonObject header = this.header.deepCopy();
				header.add("clip", clip);
				// The recording's card and Studio read their title from the session: a clip is called what happened.
				if (clip.has("title") && header.has("session") && header.get("session").isJsonObject())
				{
					header.getAsJsonObject("session").add("title", clip.get("title"));
				}
				if (file.open(header).isCompletedExceptionally()) { return false; }
				packBatch(fresh);
				if (!file.adopt(packed)) { return false; }
				release();
				this.file = file;
				return true;
			}
		}
	}

	private void release()
	{
		fresh = new ArrayList<>();
		header = null;
		count = 0;
	}

	synchronized int size() { return count; }

	@Override
	public synchronized CompletableFuture<Void> finish()
	{
		if (file != null) { return file.finish(); }
		release();
		state = State.COMPLETE;
		return CompletableFuture.completedFuture(null);
	}

	@Override
	public synchronized CompletableFuture<Void> openStudio()
	{
		return file != null ? file.openStudio() : CompletableFuture.completedFuture(null);
	}
}
