package gg.embertide.runelite;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import lombok.RequiredArgsConstructor;
import net.runelite.api.WorldView;
import static java.lang.Math.*;

// All triggers share a rolling history so a save never consumes the next clip’s lead-in.
final class ClipBuffers {
	static final double MAX_CLIP_S = 120, SAME_EVENT_S = 1.5;

	@RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
	static final class Saved {
		final String id;
		final double seconds;
		final boolean microphone;
	}

	interface Completed { void accept(ClipTriggers.Trigger trigger, Recorder file, Saved saved); }

	interface Factory { OsrsCapture make(Recorder buffer, Map<String, String> names); }
	private LongClips history;
	private final Supplier<Gson> gson;
	private final Executor worker;
	private final Supplier<Executor> assembler;
	private final List<CompletableFuture<Void>> writing = new ArrayList<>();
	private final LongSupplier nanos;
	private final Supplier<EmbertideConfig> config;
	private final Factory factory;
	private final Function<String, Recorder> files;
	private final Completed completed;
	private volatile PluginClipRequests pluginRequests;
	private ClipTriggers.Wanted wanted;
	private String lastReason = "";
	private long lastNanos = Long.MIN_VALUE;
	private volatile boolean hopping;
	private long hopStartedNanos;
	private volatile int historyS = -1, bufferedS = -1;

	int bufferedSeconds() { return bufferedS; }

	int historySeconds() { return max(0, historyS); }

	boolean ready() { return !hopping && historyS >= 0; }

	ClipBuffers(LongSupplier nanos, Supplier<EmbertideConfig> config, Factory factory,
		Function<String, Recorder> files, Completed completed, Supplier<Gson> gson, Executor worker, Supplier<Executor> assembler) {
		this.gson = gson;
		this.worker = worker;
		this.assembler = assembler;
		this.nanos = nanos;
		this.config = config;
		this.factory = factory;
		this.files = files;
		this.completed = completed;
	}

	void each(Consumer<OsrsCapture> action) { if (history != null) history.each(action); }

	void all(Consumer<OsrsCapture> action) { if (!hopping && history != null) history.all(action); }

	void watch(JsonObject row) {
		var trigger = ClipTriggers.of(row, wanted);
		if (trigger == null) return;
		long now = nanos.getAsLong();
		boolean same = trigger.reason.equals(lastReason) && (now - lastNanos)/1e9 < SAME_EVENT_S;
		lastReason = trigger.reason;
		lastNanos = now;
		if (same) return;
		queue(trigger, now);
	}

	void queue(ClipTriggers.Trigger trigger, long now) {
		if (history != null) history.queue(trigger, now, config.get().clipBefore(), config.get().clipAfter());
	}

	PluginClipRequests pluginRequests() { return pluginRequests; }

	boolean running() { return !hopping && history != null && history.running(); }

	boolean hopping() { return hopping; }

	void beginHop() {
		if (!running()) return;
		hopStartedNanos = nanos.getAsLong();
		all(c -> c.loading(true));
		rediscover();
		hopping = true;
	}

	boolean resumeHop(String account) {
		if (history == null || !history.belongsTo(account)) {
			stop("logged out");
			return false;
		}
		hopping = false;
		long now = nanos.getAsLong();
		history.resume(hopStartedNanos, now);
		if (now - hopStartedNanos >= LongClips.SECOND * MAX_CLIP_S) {
			stop("hop timeout");
			return false;
		}
		return running();
	}

	void sceneChanged(WorldView view) { if (history != null) history.sceneChanged(view); }

	void rediscover() { if (history != null) history.rediscover(); }

	void tick(boolean can, ClipTriggers.Wanted wanted, int beforeS, int afterS) {
		this.wanted = wanted;
		long now = nanos.getAsLong();
		if (!can || wanted == null || !wanted.any()) {
			stop("clips off");
			return;
		}

		int retain = max(5, min(600, wanted.beforeSeconds(beforeS)));
		if (history == null) {
			history = new LongClips(gson.get(), worker, assembler.get(), factory, files, this::watch, completed, writing);
		}
		history.tick(now, afterS, retain);
		bufferedS = history.running() ? history.available() : -1;
		historyS = min(beforeS, bufferedS);
		if (!wanted.plugins || !running()) { pluginRequests = null; }
		else if (pluginRequests == null) { pluginRequests = new PluginClipRequests(); }
	}

	void clientTick() { each(OsrsCapture::clientTick); }

	void clipKey() { all(c -> c.clipMark(0)); }

	CompletableFuture<Void> stop(String why) {
		if (history != null) history.stop(nanos.getAsLong());
		writing.removeIf(CompletableFuture::isDone);
		history = null;
		pluginRequests = null;
		bufferedS = -1;
		historyS = -1;
		hopping = false;
		lastReason = "";
		return writing.isEmpty() ? CompletableFuture.completedFuture(null)
			: CompletableFuture.allOf(writing.toArray(new CompletableFuture<?>[0]));
	}
}
