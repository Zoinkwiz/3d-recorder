package gg.embertide.runelite;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

final class ClipBuffer implements Recorder {
	static final int MAX_ROWS = 60_000, BATCH = 64;
	private static final int BATCH_SAMPLES = 4096;
	private final Gson gson;
	private final Executor worker;
	private final Object packing = new Object();
	private PackedRows packed;
	private JsonObject header;

	private List<JsonObject> fresh = new ArrayList<>();
	private boolean packQueued;
	private int count, freshSamples;
	private final Consumer<JsonObject> watcher;
	private State state = State.IDLE;
	private Recorder file;

	ClipBuffer(Consumer<JsonObject> watcher, Gson gson, Executor worker) {
		this.gson = gson;
		this.worker = worker;
		this.watcher = watcher;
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
		if (!record.has("type") || !record.get("type").isJsonPrimitive()
			|| !RowTypes.MOTION.equals(record.get("type").getAsString())
			|| !record.has("payload") || !record.get("payload").isJsonObject()) { return 0; }
		var payload = record.getAsJsonObject("payload");
		return payload.has("samples") && payload.get("samples").isJsonArray() ? payload.getAsJsonArray("samples").size() : 0;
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
				fresh = new ArrayList<>();
			}
			try {
				packBatch(batch);
			} catch (RuntimeException e) {
				synchronized (this) { state = State.FAILED; }
			}
		}
	}

	private void packBatch(List<JsonObject> batch) {
		if (packed == null) packed = new PackedRows(new RowEncoder(gson, RowEncoder.compacts(header)));
		List<byte[]> lines = new ArrayList<>(batch.size());
		long plain = 0;
		for (var row : batch) {
			lines.add(packed.encoder.encode(row));
			packed.encoder.kept();
			plain += packed.encoder.plain();
		}
		packed.add(lines, plain);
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
				if (file.open(header).isCompletedExceptionally()) return false;
				packBatch(fresh);
				if (!file.adopt(packed)) return false;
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
