package gg.embertide.runelite;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import lombok.RequiredArgsConstructor;
import net.runelite.api.WorldView;
import static java.lang.Math.*;

// Short windows overlap. A kept slot writes through the tail while the others stay in memory.
final class ClipBuffers {
	static final double MAX_CLIP_S = 120, SAME_EVENT_S = 1.5;

	static final class Slot {
		final OsrsCapture capture;
		final ClipBuffer buffer;
		long startedNanos;
		boolean rediscover = true;
		ClipTriggers.Trigger trigger;
		long clipFromNanos = -1, keepUntilNanos = -1;

		Slot(OsrsCapture capture, ClipBuffer buffer, long startedNanos) {
			this.capture = capture;
			this.buffer = buffer;
			this.startedNanos = startedNanos;
		}

		boolean kept() { return keepUntilNanos >= 0; }
	}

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
	private final List<Slot> slots = new ArrayList<>();
	private final LongSupplier nanos;
	private final Function<Consumer<JsonObject>, ClipBuffer> buffers;
	private final Factory factory;
	private final Function<String, Recorder> files;
	private final Completed completed;
	private volatile PluginClipRequests pluginRequests;
	private ClipTriggers.Wanted wanted;
	private ClipTriggers.Trigger pending;
	private long pendingNanos = -1;
	private String lastReason = "";
	private long lastNanos = Long.MIN_VALUE;
	private volatile boolean hopping;
	private long hopStartedNanos;
	private volatile int historyS = -1, bufferedS = -1;

	int bufferedSeconds() { return bufferedS; }

	int historySeconds() { return max(0, historyS); }

	boolean ready() { return !hopping && historyS >= 0; }

	ClipBuffers(LongSupplier nanos, Function<Consumer<JsonObject>, ClipBuffer> buffers, Factory factory,
		Function<String, Recorder> files, Completed completed, Supplier<Gson> gson, Executor worker, Supplier<Executor> assembler) {
		this.gson = gson;
		this.worker = worker;
		this.assembler = assembler;
		this.nanos = nanos;
		this.buffers = buffers;
		this.factory = factory;
		this.files = files;
		this.completed = completed;
	}

	static final double TICK_MARGIN = 1.2;

	static double spacing(int beforeS, int afterS) {
		return max(1, min(max(10, beforeS), MAX_CLIP_S - beforeS - afterS - TICK_MARGIN));
	}

	static double extended(double fromS, double untilS, double nowS, double afterS) {
		return min(fromS + MAX_CLIP_S, max(untilS, nowS + afterS));
	}

	void each(Consumer<OsrsCapture> action) {
		if (history != null) { history.each(action); return; }
		for (var slot : new ArrayList<>(slots)) {
			if (!slot.rediscover && slot.capture.recording()) action.accept(slot.capture);
		}
	}

	void all(Consumer<OsrsCapture> action) {
		if (hopping) return;
		if (history != null) { history.all(action); return; }
		for (var slot : new ArrayList<>(slots)) action.accept(slot.capture);
	}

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
		if (history != null) { history.queue(trigger, now); return; }
		if (pending == null) {
			pending = trigger;
			pendingNanos = now;
		} else {
			pending.requests.addAll(trigger.requests);
			pendingNanos = max(pendingNanos, now);
		}
	}

	PluginClipRequests pluginRequests() { return pluginRequests; }

	boolean running() { return !hopping && (history != null ? history.running() : !slots.isEmpty()); }

	boolean hopping() { return hopping; }

	void beginHop(int afterS) {
		if (!running()) return;
		hopStartedNanos = nanos.getAsLong();

		takeTrigger(hopStartedNanos, afterS);
		all(c -> c.loading(true));
		rediscover();
		hopping = true;
	}

	boolean resumeHop(String account) {
		if (history != null && !history.belongsTo(account) || slots.stream().anyMatch(slot -> !slot.capture.belongsTo(account))) {
			stop("logged out");
			return false;
		}
		hopping = false;
		long now = nanos.getAsLong();
		long pause = now - hopStartedNanos;
		if (history != null) {
			history.resume(hopStartedNanos, now);
			return running();
		}
		for (var slot : new ArrayList<>(slots)) {
			if (slot.kept()) {
				slot.keepUntilNanos = min(slot.keepUntilNanos + pause, slot.clipFromNanos + (long) (MAX_CLIP_S*1e9));
				if (now >= slot.keepUntilNanos) seal(slot, "clip");
			} else if (!slot.capture.opened() || slot.capture.seconds() >= MAX_CLIP_S) { drop(slot); }
			else { slot.startedNanos += pause; }
		}
		if (slots.isEmpty()) historyS = -1;
		return running();
	}

	void sceneChanged(WorldView view) {
		if (history != null) { history.sceneChanged(view); return; }
		for (var slot : slots) {
			slot.capture.sceneChanged(view);
			slot.rediscover = true;
		}
	}

	void rediscover() {
		if (history != null) { history.rediscover(); return; }
		for (var slot : slots) slot.rediscover = true;
	}

	void tick(boolean can, ClipTriggers.Wanted wanted, int beforeS, int afterS) {
		this.wanted = wanted;
		long now = nanos.getAsLong();
		if (!can || wanted == null || !wanted.any()) {
			stop("clips off");
			return;
		}

		int retain = max(5, min(600, wanted.beforeSeconds(beforeS)));
		if (retain > 45) {
			if (history == null) {
				stop("buffer length changed");
				history = new LongClips(gson.get(), worker, assembler.get(), factory, files, this::watch, completed, writing);
			}
			history.tick(now, beforeS, afterS, retain);
			bufferedS = history.running() ? history.available() : -1;
			historyS = min(beforeS, bufferedS);
			updateRequests(wanted);
			return;
		}
		if (history != null) stop("buffer length changed");
		takeTrigger(now, afterS);
		double interval = spacing(beforeS, afterS);
		double period = interval + max(10, beforeS);
		double newestAge = Double.POSITIVE_INFINITY;
		int active = 0;
		for (var slot : new ArrayList<>(slots)) {
			if (!slot.capture.opened()) slot.startedNanos = now;
			double age = (now - slot.startedNanos)/1e9;
			if (slot.kept()) {
				if (now >= slot.keepUntilNanos || !slot.capture.recording()) seal(slot, "clip");
			} else if (slot.capture.exhausted() || slot.capture.seconds() >= MAX_CLIP_S
				|| (age >= period && hasReplacement(slot, now, beforeS))) {
				drop(slot);
			} else {
				newestAge = min(newestAge, age);
				active++;
			}
		}

		if (active < 4 && newestAge >= interval) {
			ClipBuffer buffer = buffers.apply(this::watch);
			OsrsCapture capture = factory.make(buffer, new HashMap<>());
			if (capture != null) slots.add(new Slot(capture, buffer, now));
		}
		for (var slot : new ArrayList<>(slots)) {
			if (!slot.capture.recording()) continue;
			double age = (now - slot.startedNanos)/1e9;
			double remaining = slot.kept() ? (slot.keepUntilNanos - now)/1e9
				: max(0, period - age) + afterS;
			slot.capture.coverClip(remaining + TICK_MARGIN);
			boolean opening = slot.rediscover;
			if (slot.capture.tick(slot.rediscover)) slot.rediscover = false;
			if (opening) slot.capture.clientTick();
		}
		Slot available = source(afterS);
		historyS = available == null ? -1 : (int) max(0, (now - available.startedNanos)/1e9);
		updateRequests(wanted);
	}

	private void updateRequests(ClipTriggers.Wanted wanted) {
		if (!wanted.plugins || !running()) { pluginRequests = null; }
		else if (pluginRequests == null) { pluginRequests = new PluginClipRequests(); }
	}

	void clientTick() {
		if (history != null) { history.each(OsrsCapture::clientTick); return; }
		for (var slot : slots) {
			if (!slot.rediscover && slot.capture.recording()) slot.capture.clientTick();
		}
	}

	void clipKey() { all(c -> c.clipMark(0)); }

	CompletableFuture<Void> stop(String why) {
		if (history != null) history.stop(nanos.getAsLong());
		writing.removeIf(CompletableFuture::isDone);
		history = null;
		pluginRequests = null;
		bufferedS = -1;
		historyS = -1;
		hopping = false;
		if (pending != null) completed.accept(pending, null, null);
		pending = null;
		lastReason = "";
		for (var slot : new ArrayList<>(slots)) {
			if (slot.kept()) { seal(slot, why); } else { drop(slot); }
		}
		return writing.isEmpty() ? CompletableFuture.completedFuture(null)
			: CompletableFuture.allOf(writing.toArray(new CompletableFuture<?>[0]));
	}

	private void takeTrigger(long now, int afterS) {
		var trigger = pending;
		long at = pendingNanos;
		pending = null;
		if (trigger == null) return;
		for (var slot : slots) {
			if (slot.kept()) {
				double from = slot.clipFromNanos/1e9;
				slot.trigger.requests.addAll(trigger.requests);
				slot.keepUntilNanos = (long) (extended(from, slot.keepUntilNanos/1e9, at/1e9, afterS)*1e9);
				return;
			}
		}
		Slot oldest = source(afterS);
		if (oldest == null) {
			completed.accept(trigger, null, null);
			return;
		}
		double atS = max(0, oldest.capture.seconds() - (now - at)/1e9);
		var clip = new JsonObject();
		clip.addProperty("reason", trigger.reason);
		clip.addProperty("title", trigger.title);
		clip.addProperty("at_s", round(atS*1000)/1000.0);
		clip.addProperty("after_s", afterS);
		Recorder file = files.apply(trigger.fileTag);
		if (file == null || !oldest.buffer.keep(file, clip)) {
			drop(oldest);
			completed.accept(trigger, null, null);
			return;
		}
		oldest.clipFromNanos = at - (long) (atS*1e9);
		oldest.keepUntilNanos = min(at + (long) (afterS*1e9), oldest.clipFromNanos + (long) (MAX_CLIP_S*1e9));
		oldest.trigger = trigger;
	}

	private boolean hasReplacement(Slot current, long now, int beforeS) {
		for (var slot : slots) {
			if (!slot.kept() && slot.startedNanos > current.startedNanos && slot.capture.opened()
				&& (now - slot.startedNanos)/1e9 >= beforeS) { return true; }
		}
		return false;
	}

	private Slot source(int afterS) {
		Slot first = null;
		for (var slot : slots) {
			if (!slot.capture.opened()) continue;
			if (first == null) first = slot;
			if (slot.kept() || slot.capture.seconds() + afterS <= MAX_CLIP_S) return slot;
		}
		return first;
	}

	private void seal(Slot slot, String why) {
		slots.remove(slot);
		Recorder file = slot.buffer.file();
		var trigger = slot.trigger;
		slot.capture.finish(why, false, true).whenComplete((ignored, failed) -> {
			completed.accept(trigger, failed == null ? file : null,
				new Saved(slot.capture.session().id, slot.capture.seconds(), slot.capture.hasMicrophone()));
		});
	}

	private void drop(Slot slot) {
		slots.remove(slot);
		slot.capture.finish("not kept", false, true);
	}
}
