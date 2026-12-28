package gg.embertide.runelite;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.zip.*;
import lombok.RequiredArgsConstructor;

// One checkpoint of shared rolling history. Evict whole checkpoints so a clip can rebuild its scene.
final class ClipHistory implements Recorder {
	static final int BATCH = 64, MAX_PENDING = 2048;
	private final Gson gson;
	private final Executor worker;
	private final Consumer<JsonObject> watch;
	private final AtomicInteger pending;
	private final List<CompletableFuture<Block>> blocks = new ArrayList<>();
	private List<JsonObject> fresh = new ArrayList<>();
	JsonObject header;
	int count, samples, cells;
	final List<Reset> resets = new ArrayList<>();
	volatile boolean failed;
	volatile long bytes, plain;
	private boolean closed;

	@RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
	static final class Reset {
		final int index;
		final double time;
		final JsonObject scene;
	}

	ClipHistory(Gson gson, Executor worker, Consumer<JsonObject> watch, AtomicInteger pending) {
		this.gson = gson;
		this.worker = worker;
		this.watch = watch;
		this.pending = pending;
	}

	@Override
	public State state() { return failed ? State.FAILED : closed ? State.COMPLETE : header == null ? State.IDLE : State.READY; }

	@Override public String error() { return failed ? "Clip buffer full" : ""; }

	@Override
	public CompletableFuture<Void> open(JsonObject header) {
		this.header = header;
		return CompletableFuture.completedFuture(null);
	}

	@Override
	public boolean enqueue(JsonObject row, boolean control) {
		if (closed || failed) return false;
		if (control) return true;
		if (count >= MccrFileRecorder.MAX_RECORDS || pending.get() >= MAX_PENDING) {
			failed = true;
			return false;
		}
		var type = row.get("type").getAsString();
		var payload = row.getAsJsonObject("payload");
		if (RowTypes.MOTION.equals(type)) samples += payload.getAsJsonArray("samples").size();
		if (RowTypes.POSES.equals(type)) samples += payload.getAsJsonArray("poses").size();
		if (RowTypes.POSITION.equals(type)) samples++;
		if (RowTypes.SNAPSHOT.equals(type)) cells += payload.getAsJsonArray("cells").size();
		if (RowTypes.SCENE.equals(type)) resets.add(new Reset(count, row.get("elapsed_s").getAsDouble(), payload));
		count++;
		fresh.add(row);
		if (fresh.size() >= BATCH) flush();
		watch.accept(row);
		return !failed;
	}

	private void flush() {
		if (fresh.isEmpty()) return;
		var batch = fresh;
		fresh = new ArrayList<>();
		pending.addAndGet(batch.size());
		try {
			blocks.add(CompletableFuture.supplyAsync(() -> Block.pack(gson, batch), worker)
				.whenComplete((block, error) -> {
					if (error != null) { failed = true; }
					else { synchronized (this) { bytes += block.data.length; plain += block.plain; } }
					pending.addAndGet(-batch.size());
				}));
		} catch (RuntimeException rejected) {
			pending.addAndGet(-batch.size());
			failed = true;
		}
	}

	List<CompletableFuture<Block>> snapshot() {
		flush();
		if (failed) throw new IllegalStateException(error());
		return List.copyOf(blocks);
	}

	@Override
	public CompletableFuture<Void> finish() {
		flush();
		closed = true;
		return CompletableFuture.completedFuture(null);
	}

	@Override public CompletableFuture<Void> openStudio() { return CompletableFuture.completedFuture(null); }

	static final class Block {
		private final byte[] data;
		private final int plain;

		private Block(byte[] data, int plain) { this.data = data; this.plain = plain; }

		static Block pack(Gson gson, List<JsonObject> batch) {
			var bytes = new ByteArrayOutputStream();
			var fast = new Deflater(Deflater.BEST_SPEED);
			int plain = 0;
			try (DeflaterOutputStream out = new DeflaterOutputStream(bytes, fast, 8192)) {
				var writer = new RowWriter();
				for (var row : batch) {
					byte[] line = writer.line(gson, row);
					plain += line.length;
					out.write(line);
				}
			} catch (IOException e) { throw new IllegalStateException(e); } finally { fast.end(); }
			return new Block(bytes.toByteArray(), plain);
		}

		void read(Gson gson, Consumer<JsonObject> accept) {
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(
				new InflaterInputStream(new ByteArrayInputStream(data)), StandardCharsets.UTF_8))) {
				String line;
				while ((line = reader.readLine()) != null) accept.accept(gson.fromJson(line, JsonObject.class));
			} catch (IOException e) { throw new IllegalStateException(e); }
		}
	}
}
