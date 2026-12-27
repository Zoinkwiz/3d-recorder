package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.runelite.api.WorldView;

/**
 * Always clip: recent play kept in memory, and a clip file saved when something the player ticked happens, whether or
 * not they are recording.
 *
 * LongClips keeps one rolling history for longer saves. For shorter ones, staggered captures keep room
 * for both the requested look-back and the tail. A trigger keeps the oldest suitable capture:
 * what it holds is written to a file and it carries on into that file until `after` seconds past the last trigger,
 * then seals as an ordinary recording with a `clip` header. Each clip is a whole recording that opens on its own,
 * made by the same code that makes every recording. Nothing reaches the disk without a trigger.
 */
final class ClipBuffers
{
	/** The longest staggered short clip, including extensions. Also bounds the tail of a long clip. */
	static final double MAX_CLIP_S = 120;
	/** Two triggers of one kind this close are one event, seen by both captures. */
	static final double SAME_EVENT_S = 1.5;

	static final class Slot
	{
		final OsrsCapture capture;
		final ClipBuffer buffer;
		/** Start for rotation, advanced by time spent hopping. The recording keeps its wall clock. */
		long startedNanos;
		boolean rediscover = true;
		/** Once kept, the first trigger names the clip even when other events extend it. */
		ClipTriggers.Trigger trigger;
		/** Once kept: when the clip began on the wall clock, and when it ends. */
		long clipFromNanos = -1, keepUntilNanos = -1;

		Slot(OsrsCapture capture, ClipBuffer buffer, long startedNanos)
		{
			this.capture = capture;
			this.buffer = buffer;
			this.startedNanos = startedNanos;
		}

		boolean kept() { return keepUntilNanos >= 0; }
	}

	static final class Saved
	{
		final String id;
		final double seconds;
		final boolean microphone;

		Saved(String id, double seconds, boolean microphone)
		{
			this.id = id;
			this.seconds = seconds;
			this.microphone = microphone;
		}
	}

	/** A completed save, usually on the file worker. A null file means the clip could not be saved. */
	interface Completed
	{
		void accept(ClipTriggers.Trigger trigger, Recorder file, Saved saved);
	}

	/** Makes a capture into memory: the buffer to write into, and the capture, already started. */
	interface Factory
	{
		OsrsCapture make(Recorder buffer, Map<String, String> names);
	}

	private LongClips history;
	private final Supplier<Gson> gson;
	private final Executor worker;
	private final Supplier<Executor> assembler;
	private final List<CompletableFuture<Void>> writing = new ArrayList<>();
	private final List<Slot> slots = new ArrayList<>();
	private final LongSupplier nanos;
	/** Makes a buffer whose rows the given watcher sees. */
	private final Function<Consumer<JsonObject>, ClipBuffer> buffers;
	private final Factory factory;
	/** A file recorder named after the trigger's file tag. */
	private final Function<String, Recorder> files;
	private final Completed completed;
	/** Shared with message senders. Stopping the buffer invalidates requests waiting for the client thread. */
	private volatile PluginClipRequests pluginRequests;
	private ClipTriggers.Wanted wanted;
	private ClipTriggers.Trigger pending;
	private long pendingNanos = -1;
	private String lastReason = "";
	private long lastNanos = Long.MIN_VALUE;
	private volatile boolean hopping;
	private long hopStartedNanos;
	/** Playable seconds at the last game tick. The sidebar never walks the client thread's slot list. */
	private volatile int historyS = -1;
	private volatile int bufferedS = -1;

	int bufferedSeconds() { return bufferedS; }

	int historySeconds() { return Math.max(0, historyS); }

	boolean ready() { return !hopping && historyS >= 0; }

	ClipBuffers(LongSupplier nanos, Function<Consumer<JsonObject>, ClipBuffer> buffers, Factory factory,
		Function<String, Recorder> files, Completed completed, Supplier<Gson> gson, Executor worker, Supplier<Executor> assembler)
	{
		this.gson = gson;
		this.worker = worker;
		this.assembler = assembler;
		this.nanos = nanos;
		this.buffers = buffers;
		this.factory = factory;
		this.files = files;
		this.completed = completed;
	}

	/** Leave two game ticks for rounding the rotation and acting on a trigger. */
	static final double TICK_MARGIN = 1.2;

	static double spacing(int beforeS, int afterS)
	{
		return Math.max(1, Math.min(Math.max(10, beforeS), MAX_CLIP_S - beforeS - afterS - TICK_MARGIN));
	}

	/** Where a kept clip ends after another trigger at `nowS`: `after` past it, and never past MAX_CLIP_S from its start. */
	static double extended(double fromS, double untilS, double nowS, double afterS)
	{
		return Math.min(fromS + MAX_CLIP_S, Math.max(untilS, nowS + afterS));
	}

	/** Every capture in memory that has its scene, for the plugin's events. */
	void each(Consumer<OsrsCapture> action)
	{
		if (history != null) { history.each(action); return; }
		for (Slot slot : new ArrayList<>(slots))
		{
			if (!slot.rediscover && slot.capture.recording()) { action.accept(slot.capture); }
		}
	}

	/** Every capture in memory, scene or not, for the events a capture takes before its first scene. */
	void all(Consumer<OsrsCapture> action)
	{
		if (hopping) { return; }
		if (history != null) { history.all(action); return; }
		for (Slot slot : new ArrayList<>(slots)) { action.accept(slot.capture); }
	}

	/** The rows the captures write, checked for a trigger; acted on at the next tick. */
	void watch(JsonObject row)
	{
		ClipTriggers.Trigger trigger = ClipTriggers.of(row, wanted);
		if (trigger == null) { return; }
		long now = nanos.getAsLong();
		boolean same = trigger.reason.equals(lastReason) && (now - lastNanos) / 1e9 < SAME_EVENT_S;
		lastReason = trigger.reason;
		lastNanos = now;
		if (same) { return; }
		queue(trigger, now);
	}

	/** Rows and plugin requests use the same overlap rules. Called on the client thread. */
	void queue(ClipTriggers.Trigger trigger, long now)
	{
		if (history != null) { history.queue(trigger, now); return; }
		if (pending == null)
		{
			pending = trigger;
			pendingNanos = now;
		}
		else
		{
			// A second trigger before the tick: the clip is the first one's, and runs past both.
			pending.requests.addAll(trigger.requests);
			pendingNanos = Math.max(pendingNanos, now);
		}
	}

	PluginClipRequests pluginRequests() { return pluginRequests; }

	boolean running() { return !hopping && (history != null ? history.running() : !slots.isEmpty()); }

	boolean hopping() { return hopping; }

	/** Hold the rolling captures and any clip in progress until the same account arrives. */
	void beginHop(int afterS)
	{
		if (!running()) { return; }
		hopStartedNanos = nanos.getAsLong();
		// A trigger since the last tick belongs to the world we are leaving.
		takeTrigger(hopStartedNanos, afterS);
		all(c -> c.loading(true));
		rediscover();
		hopping = true;
	}

	/** Pause rotation and the time after a trigger during the hop, without extending the clip length limit. */
	boolean resumeHop(String account)
	{
		// Compare with the owner at capture time. The client may already have cleared it at HOPPING.
		if (history != null && !history.belongsTo(account) || slots.stream().anyMatch(slot -> !slot.capture.belongsTo(account)))
		{
			stop("logged out");
			return false;
		}
		hopping = false;
		long now = nanos.getAsLong();
		long pause = now - hopStartedNanos;
		if (history != null)
		{
			history.resume(hopStartedNanos, now);
			return running();
		}
		for (Slot slot : new ArrayList<>(slots))
		{
			if (slot.kept())
			{
				slot.keepUntilNanos = Math.min(slot.keepUntilNanos + pause, slot.clipFromNanos + (long) (MAX_CLIP_S * 1e9));
				if (now >= slot.keepUntilNanos) { seal(slot, "clip"); }
			}
			else if (!slot.capture.opened() || slot.capture.seconds() >= MAX_CLIP_S) { drop(slot); }
			else { slot.startedNanos += pause; }
		}
		if (slots.isEmpty()) { historyS = -1; }
		return running();
	}

	/** The scene changed or a load began: every capture in memory finds its scene again. */
	void sceneChanged(WorldView view)
	{
		if (history != null) { history.sceneChanged(view); return; }
		for (Slot slot : slots)
		{
			slot.capture.sceneChanged(view);
			slot.rediscover = true;
		}
	}

	void rediscover()
	{
		if (history != null) { history.rediscover(); return; }
		for (Slot slot : slots) { slot.rediscover = true; }
	}

	/**
	 * A game tick: keep a clip a trigger asked for, seal clips whose time is up, start captures again. `can` is false
	 * while there is nothing to clip (logged out, no folder, nothing ticked): every capture in memory is dropped and a
	 * clip being kept is sealed.
	 */
	void tick(boolean can, ClipTriggers.Wanted wanted, int beforeS, int afterS)
	{
		this.wanted = wanted;
		long now = nanos.getAsLong();
		if (!can || wanted == null || !wanted.any())
		{
			stop("clips off");
			return;
		}
		// A short capture can be twice the lookback plus the entire 30-second tail.
		int retain = Math.max(5, Math.min(600, wanted.beforeSeconds(beforeS)));
		if (retain > 45)
		{
			if (history == null)
			{
				stop("buffer length changed");
				history = new LongClips(gson.get(), worker, assembler.get(), factory, files, this::watch, completed, writing);
			}
			history.tick(now, beforeS, afterS, retain);
			bufferedS = history.running() ? history.available() : -1;
			historyS = Math.min(beforeS, bufferedS);
			updateRequests(wanted);
			return;
		}
		if (history != null) { stop("buffer length changed"); }
		takeTrigger(now, afterS);
		double interval = spacing(beforeS, afterS);
		double period = interval + Math.max(10, beforeS);
		double newestAge = Double.POSITIVE_INFINITY;
		int active = 0;
		for (Slot slot : new ArrayList<>(slots))
		{
			// Time on the welcome screen is not buffered play.
			if (!slot.capture.opened()) { slot.startedNanos = now; }
			double age = (now - slot.startedNanos) / 1e9;
			if (slot.kept())
			{
				if (now >= slot.keepUntilNanos || !slot.capture.recording()) { seal(slot, "clip"); }
			}
			else if (slot.capture.exhausted() || slot.capture.seconds() >= MAX_CLIP_S
				|| (age >= period && hasReplacement(slot, now, beforeS)))
			{
				drop(slot);
			}
			else
			{
				newestAge = Math.min(newestAge, age);
				active++;
			}
		}
		// Bound the number of overlapping short captures, even after a settings change.
		if (active < 4 && newestAge >= interval)
		{
			ClipBuffer buffer = buffers.apply(this::watch);
			OsrsCapture capture = factory.make(buffer, new HashMap<>());
			if (capture != null) { slots.add(new Slot(capture, buffer, now)); }
		}
		for (Slot slot : new ArrayList<>(slots))
		{
			if (!slot.capture.recording()) { continue; }
			double age = (now - slot.startedNanos) / 1e9;
			double remaining = slot.kept() ? (slot.keepUntilNanos - now) / 1e9
				: Math.max(0, period - age) + afterS;
			slot.capture.coverClip(remaining + TICK_MARGIN);
			boolean opening = slot.rediscover;
			if (slot.capture.tick(slot.rediscover)) { slot.rediscover = false; }
			if (opening) { slot.capture.clientTick(); }
		}
		Slot available = source(afterS);
		historyS = available == null ? -1 : (int) Math.max(0, (now - available.startedNanos) / 1e9);
		updateRequests(wanted);
	}

	private void updateRequests(ClipTriggers.Wanted wanted)
	{
		if (!wanted.plugins || !running()) { pluginRequests = null; }
		else if (pluginRequests == null) { pluginRequests = new PluginClipRequests(); }
	}

	void clientTick()
	{
		if (history != null) { history.each(OsrsCapture::clientTick); return; }
		for (Slot slot : slots)
		{
			if (!slot.rediscover && slot.capture.recording()) { slot.capture.clientTick(); }
		}
	}

	/** The Clip that key with no recording running: a trigger like any other, when clips run. */
	void clipKey()
	{
		// A key press on arrival can mark the buffered play before the first new scene tick.
		all(c -> c.clipMark(0));
	}

	/** Seals a clip being kept and drops every capture in memory. */
	CompletableFuture<Void> stop(String why)
	{
		if (history != null) { history.stop(nanos.getAsLong()); }
		writing.removeIf(CompletableFuture::isDone);
		history = null;
		pluginRequests = null;
		bufferedS = -1;
		historyS = -1;
		hopping = false;
		if (pending != null) { completed.accept(pending, null, null); }
		pending = null;
		lastReason = "";
		for (Slot slot : new ArrayList<>(slots))
		{
			if (slot.kept()) { seal(slot, why); }
			else { drop(slot); }
		}
		return writing.isEmpty() ? CompletableFuture.completedFuture(null)
			: CompletableFuture.allOf(writing.toArray(new CompletableFuture<?>[0]));
	}

	private void takeTrigger(long now, int afterS)
	{
		ClipTriggers.Trigger trigger = pending;
		long at = pendingNanos;
		pending = null;
		if (trigger == null) { return; }
		for (Slot slot : slots)
		{
			if (slot.kept())
			{
				double from = slot.clipFromNanos / 1e9;
				slot.trigger.requests.addAll(trigger.requests);
				slot.keepUntilNanos = (long) (extended(from, slot.keepUntilNanos / 1e9, at / 1e9, afterS) * 1e9);
				return;
			}
		}
		Slot oldest = source(afterS);
		if (oldest == null)
		{
			completed.accept(trigger, null, null);
			return;
		}
		double atS = Math.max(0, oldest.capture.seconds() - (now - at) / 1e9);
		JsonObject clip = new JsonObject();
		clip.addProperty("reason", trigger.reason);
		clip.addProperty("title", trigger.title);
		clip.addProperty("at_s", Math.round(atS * 1000) / 1000.0);
		clip.addProperty("after_s", afterS);
		Recorder file = files.apply(trigger.fileTag);
		if (file == null || !oldest.buffer.keep(file, clip))
		{
			drop(oldest);
			completed.accept(trigger, null, null);
			return;
		}
		oldest.clipFromNanos = at - (long) (atS * 1e9);
		oldest.keepUntilNanos = Math.min(at + (long) (afterS * 1e9), oldest.clipFromNanos + (long) (MAX_CLIP_S * 1e9));
		oldest.trigger = trigger;
	}

	private boolean hasReplacement(Slot current, long now, int beforeS)
	{
		for (Slot slot : slots)
		{
			if (!slot.kept() && slot.startedNanos > current.startedNanos && slot.capture.opened()
				&& (now - slot.startedNanos) / 1e9 >= beforeS) { return true; }
		}
		return false;
	}

	/** Prefer a window with room for the tail. A long hop may have consumed the oldest one's wall time. */
	private Slot source(int afterS)
	{
		Slot first = null;
		for (Slot slot : slots)
		{
			if (!slot.capture.opened()) { continue; }
			if (first == null) { first = slot; }
			if (slot.kept() || slot.capture.seconds() + afterS <= MAX_CLIP_S) { return slot; }
		}
		return first;
	}

	private void seal(Slot slot, String why)
	{
		slots.remove(slot);
		Recorder file = slot.buffer.file();
		ClipTriggers.Trigger trigger = slot.trigger;
		slot.capture.finish(why, false, true).whenComplete((ignored, failed) ->
		{
			completed.accept(trigger, failed == null ? file : null,
				new Saved(slot.capture.session().id, slot.capture.seconds(), slot.capture.hasMicrophone()));
		});
	}

	private void drop(Slot slot)
	{
		slots.remove(slot);
		slot.capture.finish("not kept", false, true);
	}
}
