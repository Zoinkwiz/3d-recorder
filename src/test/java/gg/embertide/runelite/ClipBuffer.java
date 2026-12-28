package gg.embertide.runelite;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

// Legacy short-buffer fixture for compatibility and packed-row tests.
final class ClipBuffer implements Recorder {
	static final int MAX_ROWS = 60_000, BATCH = 64;
	private static final int BATCH_SAMPLES = 4096;
	private final Consumer<JsonObject> watcher;
	private final Gson gson;
	private final Executor worker;
	private final Object packing = new Object();
	private PackedRows packed;
	private JsonObject header;

	private List<JsonObject> fresh = new ArrayList<>(BATCH);
	private boolean packQueued, compact;
	private int count, freshSamples;
	private State state = State.IDLE;
	private Recorder file;

	ClipBuffer(Consumer<JsonObject> watcher, Gson gson, Executor worker) {
		this.watcher = watcher;
		this.gson = gson;
		this.worker = worker;
	}

	@Override public synchronized State state() { return file != null ? file.state() : state; }

	@Override public synchronized String error() { return file != null ? file.error() : ""; }

	synchronized boolean kept() { return file != null; }

	synchronized Recorder file() { return file; }

	@Override
	public synchronized CompletableFuture<Void> open(JsonObject header) {
		if (state != State.IDLE) return CompletableFuture.failedFuture(new IllegalStateException("Recording already opened."));
		state = State.READY;
		this.header = header;
		compact = RowEncoder.compacts(header);
		count = 1;
		return CompletableFuture.completedFuture(null);
	}

	@Override
	public boolean enqueue(JsonObject record, boolean control) {
		Recorder to;
		boolean pack = false;
		synchronized (this) {
			to = file;
			if (to == null) {
				if (state != State.READY || (count >= MAX_ROWS && !control)) return false;
				fresh.add(record);
				count++;
				if (!packQueued) freshSamples += motionSamples(record);
				pack = !packQueued && (fresh.size() >= BATCH || freshSamples >= BATCH_SAMPLES);
				packQueued |= pack;
			}
		}
		if (to != null && !to.enqueue(record, control)) return false;
		if (pack) startPacking();
		if (watcher != null) watcher.accept(record);
		return true;
	}

	private static int motionSamples(JsonObject record) {
		var type = record.get("type");
		if (type == null || !type.isJsonPrimitive() || !RowTypes.MOTION.equals(type.getAsString())) return 0;
		var payload = record.get("payload");
		if (payload == null || !payload.isJsonObject()) return 0;
		var samples = payload.getAsJsonObject().get("samples");
		return samples != null && samples.isJsonArray() ? samples.getAsJsonArray().size() : 0;
	}

	private void startPacking() {
		try {
			worker.execute(this::pack);
		} catch (RuntimeException e) {
			synchronized (this) { packQueued = false; }
		}
	}

	private void pack() {
		synchronized (packing) {
			List<JsonObject> batch;
			synchronized (this) {
				packQueued = false;
				if (file != null || state != State.READY) return;
				batch = fresh;
				freshSamples = 0;
				fresh = new ArrayList<>(BATCH);
			}
			try {
				packBatch(batch, false);
			} catch (RuntimeException e) {
				synchronized (this) { if (state == State.READY) state = State.FAILED; }
			}
		}
	}

	private void packBatch(List<JsonObject> batch, boolean atCut) {
		if (packed == null) packed = new PackedRows(new RowEncoder(gson, compact));
		List<byte[]> lines = new ArrayList<>(batch.size());
		long plain = 0;
		for (var row : batch) plain += packed.append(lines, row);
		// Skip client-thread compression only for a bounded tail. The file still applies gzip.
		if (atCut && lines.size() < BATCH && plain <= 128*1024) {
			for (byte[] line : lines) packed.chunks.add(new PackedRows.Chunk(line, 1, false));
			packed.rows += lines.size();
			packed.plain += plain;
		} else packed.add(lines, plain);
	}

	boolean keep(Recorder file, JsonObject clip) {
		synchronized (packing) {
			synchronized (this) {
				if (this.file != null || state != State.READY || header == null) return false;
				JsonObject header = this.header.deepCopy();
				header.add("clip", clip);

				if (clip.has("title") && header.has("session") && header.get("session").isJsonObject()) {
					header.getAsJsonObject("session").add("title", clip.get("title"));
				}
				packBatch(fresh, true);
				fresh.clear();
				if (packed.oversize || file.open(header).isCompletedExceptionally()) return false;
				if (!file.adopt(packed)) return false;
				// The file now owns the encoder and queued chunks. Let drained chunks go during the tail.
				packed = null;
				release();
				this.file = file;
				return true;
			}
		}
	}

	private void release() {
		fresh = new ArrayList<>();
		header = null;
		count = 0;
	}

	synchronized int size() { return count; }

	@Override
	public synchronized CompletableFuture<Void> finish() {
		if (file != null) return file.finish();
		release();
		state = State.COMPLETE;
		return CompletableFuture.completedFuture(null);
	}

	@Override
	public synchronized CompletableFuture<Void> openStudio() {
		return file != null ? file.openStudio() : CompletableFuture.completedFuture(null);
	}
}
