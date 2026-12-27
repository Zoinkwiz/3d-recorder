package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import net.runelite.api.WorldView;

/** One shared history for longer windows. Only the client thread owns captures and chooses which minutes to keep. */
final class LongClips
{
	static final long SECOND = 1_000_000_000L;
	static final long MAX_PACKED = 48L << 20;
	static final long MAX_PLAIN = 112L << 20;
	static final int MAX_SAVES = 4;
	// Keep headroom for the closing rows and the readers' limits after the opening state is rebuilt.
	private static final int ROW_BUDGET = 115_000, SAMPLE_BUDGET = 290_000, CELL_BUDGET = 95_000, SCENE_BUDGET = 120;
	private static final long MAX_DURATION = (long) OsrsCapture.MAX_SECONDS * SECOND;
	private static final long MAX_TAIL = (long) ClipBuffers.MAX_CLIP_S * SECOND;
	private final Gson gson;
	private final Executor worker, assembler;
	private final ClipBuffers.Factory factory;
	private final Function<String, Recorder> files;
	private final Consumer<JsonObject> watch;
	private final ClipBuffers.Completed completed;
	private final AtomicInteger pending = new AtomicInteger();
	// Keep stand-ins stable across checkpoints without retaining every name seen during a long login.
	private final Map<String, String> names = new LinkedHashMap<String, String>(256, .75f, true)
	{
		private long serial;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > OsrsCapture.MAX_PLAYER_ACTORS; }

		@Override
		public String computeIfAbsent(String key, Function<? super String, ? extends String> unused)
		{
			return super.computeIfAbsent(key, k -> "Adventurer " + (++serial));
		}
	};
	private final Deque<Minute> minutes = new ArrayDeque<>();
	private final List<Save> saves = new ArrayList<>();
	private final Deque<Hop> hops = new ArrayDeque<>();
	private final List<CompletableFuture<Void>> writing;
	private OsrsCapture capture;
	private ClipHistory history;
	private boolean rediscover;
	private int before, after;
	private int available;

	private static final class Minute
	{
		final long from;
		final ClipHistory history;

		Minute(long from, ClipHistory history)
		{
			this.from = from;
			this.history = history;
		}
	}

	private static final class Hop
	{
		final long from, to;

		Hop(long from, long to)
		{
			this.from = from;
			this.to = to;
		}
	}

	private static final class Save
	{
		final ClipTriggers.Trigger trigger;
		final long from, at;
		final int after;
		final Recorder file;
		long until;

		Save(ClipTriggers.Trigger trigger, long from, long at, int after, Recorder file)
		{
			this.trigger = trigger;
			this.from = from;
			this.at = at;
			this.after = after;
			this.file = file;
			until = at + after * SECOND;
		}

		long limit() { return Math.min(from + MAX_DURATION, at + MAX_TAIL); }
	}

	LongClips(Gson gson, Executor worker, Executor assembler, ClipBuffers.Factory factory, Function<String, Recorder> files,
		Consumer<JsonObject> watch, ClipBuffers.Completed completed, List<CompletableFuture<Void>> writing)
	{
		this.gson = gson;
		this.worker = worker;
		this.assembler = assembler;
		this.writing = writing;
		this.factory = factory;
		this.files = files;
		this.watch = watch;
		this.completed = completed;
	}

	boolean running() { return capture != null && capture.opened(); }
	boolean belongsTo(String account) { return capture != null && capture.belongsTo(account); }
	int available() { return available; }

	void each(Consumer<OsrsCapture> action)
	{
		if (!rediscover && running()) { action.accept(capture); }
	}

	void all(Consumer<OsrsCapture> action)
	{
		if (capture != null) { action.accept(capture); }
	}

	void sceneChanged(WorldView view)
	{
		if (capture != null) { capture.sceneChanged(view); }
		rediscover();
	}

	void rediscover() { rediscover = true; }

	void resume(long start, long now)
	{
		hops.addLast(new Hop(start, now));
		for (Save save : saves) { save.until = Math.min(save.limit(), save.until + now - start); }
		finishDue(now, false);
	}

	private long from(long at, int seconds)
	{
		long from = at - seconds * SECOND;
		for (java.util.Iterator<Hop> i = hops.descendingIterator(); i.hasNext(); )
		{
			Hop hop = i.next();
			if (hop.to <= from) { break; }
			if (hop.to <= at) { from -= hop.to - hop.from; }
		}
		return Math.max(from, at - (MAX_DURATION - MAX_TAIL));
	}

	void queue(ClipTriggers.Trigger trigger, long at)
	{
		// A different save route must never inherit the permissions of the first trigger.
		for (Save save : saves)
		{
			if (!trigger.separate() && !save.trigger.separate() && at <= save.until && at + after * SECOND <= save.limit())
			{
				save.trigger.requests.addAll(trigger.requests);
				save.until = Math.max(save.until, at + after * SECOND);
				return;
			}
		}
		writing.removeIf(CompletableFuture::isDone);
		if (minutes.isEmpty() || saves.size() + writing.size() >= MAX_SAVES)
		{
			completed.accept(trigger, null, null);
			return;
		}
		Recorder file = files.apply(trigger.fileTag);
		if (file == null) { completed.accept(trigger, null, null); return; }
		saves.add(new Save(trigger, from(at, trigger.beforeSeconds(before)), at, after, file));
	}

	void tick(long now, int before, int after, int retain)
	{
		this.before = before;
		this.after = after;
		// An asynchronous pack can finish between ticks. Check budgets before pinning a save.
		if (!saves.isEmpty()) { trim(Long.MIN_VALUE); }
		finishDue(now, false);
		if (capture != null && (capture.exhausted() || history.failed || running() && (capture.seconds() >= 60
			|| history.count >= 55_000 || history.cells >= 40_000 || history.resets.size() >= 48
			|| history.bytes >= MAX_PACKED / 2 || history.plain >= MAX_PLAIN / 2 || history.samples >= 120_000)))
		{
			capture.finish("checkpoint", false, true);
			capture = null;
		}
		if (capture == null)
		{
			history = new ClipHistory(gson, worker, watch, pending);
			capture = factory.make(history, names);
			rediscover = true;
		}
		if (capture == null) { return; }
		boolean opening = !capture.opened();
		boolean loading = rediscover;
		if (capture.tick(rediscover)) { rediscover = false; }
		if (opening && capture.opened())
		{
			minutes.addLast(new Minute(capture.session().startNanos(), history));
		}
		// Include one partial opening minute and the allowance for delayed triggers.
		capture.coverHistory(retain + after + 60 + 5, SAMPLE_BUDGET);
		if (loading && capture.opened()) { capture.clientTick(); }
		// Keep a little extra for a kill credited several ticks after the death.
		long oldest = from(now, retain + 5);
		for (Save save : saves) { oldest = Math.min(oldest, save.from); }
		trim(oldest);
		long start = minutes.isEmpty() ? now : minutes.getFirst().from;
		while (!hops.isEmpty() && hops.getFirst().to <= start) { hops.removeFirst(); }
		long play = now - start;
		for (Hop hop : hops) { play -= hop.to - hop.from; }
		available = (int) Math.max(0, play / SECOND);
	}

	private void trim(long oldest)
	{
		long bytes = 0, plain = 0;
		int rows = 0, samples = 0, cells = 0, scenes = 0;
		boolean enough = false;
		for (java.util.Iterator<Minute> it = minutes.descendingIterator(); it.hasNext(); )
		{
			Minute part = it.next();
			ClipHistory h = part.history;
			bytes += h.bytes;
			plain += h.plain;
			rows += h.count;
			samples += h.samples;
			cells += h.cells;
			scenes += h.resets.size() + 1;
			if (enough || h.failed || bytes > MAX_PACKED || plain > MAX_PLAIN || rows > ROW_BUDGET
				|| samples > SAMPLE_BUDGET || cells > CELL_BUDGET || scenes > SCENE_BUDGET)
			{
				if (h == history) { h.failed = true; }
				it.remove();
				enough = true;
			}
			else if (part.from <= oldest) { enough = true; }
		}
	}

	void stop(long now)
	{
		finishDue(now, true);
		if (capture != null) { capture.finish("not kept", false, true); }
		capture = null;
		minutes.clear();
		hops.clear();
		names.clear();
		available = 0;
	}

	private void finishDue(long now, boolean all)
	{
		if (saves.isEmpty()) { return; }
		for (Save save : new ArrayList<>(saves))
		{
			if (!all && now < save.until) { continue; }
			saves.remove(save);
			CompletableFuture<ClipBuffers.Saved> result;
			try { result = save(save, Math.min(save.until, now)); }
			catch (RuntimeException failed) { result = CompletableFuture.failedFuture(failed); }
			writing.add(result.handle((saved, failure) ->
			{
				completed.accept(save.trigger, failure == null ? save.file : null, saved);
				return null;
			}));
		}
	}

	private CompletableFuture<ClipBuffers.Saved> save(Save save, long end)
	{
		// Snapshot references on the game thread. Packing, slicing, coordinate deltas and disk I/O stay on the worker.
		List<ClipWindow.Part> parts = new ArrayList<>();
		for (Minute minute : minutes)
		{
			if (minute.from > end) { break; }
			if (minute.from <= save.from) { parts.clear(); }
			parts.add(new ClipWindow.Part(minute.from, minute.history));
		}
		if (parts.isEmpty() || parts.get(0).from > save.at) { throw new IllegalStateException("Event outside clip history"); }
		long start = Math.max(parts.get(0).from, save.from);
		CompletableFuture<?>[] packed = parts.stream().flatMap(part -> part.blocks.stream()).toArray(CompletableFuture[]::new);
		return CompletableFuture.allOf(packed).thenComposeAsync(ignored ->
			new ClipWindow(gson, parts, start, save.at, end, save.after, save.trigger).save(save.file), assembler);
	}
}
