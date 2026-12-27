package gg.embertide.runelite.viewer;

import gg.embertide.runelite.MccrFileRecorder;
import java.awt.Component;
import java.awt.Dimension;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Filepath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One recording and its playback clock, shown in the floating window. */
public class Viewer
{
	private static final Logger LOG = LoggerFactory.getLogger(Viewer.class);
	@Inject private Client client;
	@Inject private ClientThread clientThread;
	@Inject private OverlayManager overlays;
	@Inject private MouseManager mouse;
	private FloatingOverlay window;
	private FloatingPlayer floating;
	private boolean waitingForLogin;
	private volatile boolean enabled;
	private volatile WatchPanel panel;
	private volatile Filepath folder;
	private Predicate<String> pinned = name -> false;
	private BiConsumer<String, String> pin;
	private ExecutorService worker;
	private Future<?> loadTask;
	private final AtomicLong generation = new AtomicLong();
	private final AtomicLong drag = new AtomicLong();
	private final AtomicLong lifecycle = new AtomicLong();
	private final PlaybackClock clock = new PlaybackClock();
	private long controls;
	private Recording recording;
	private boolean loading;
	private long nextUi;
	private String filename = "", title = "", message = "";

	public void startUp()
	{
		lifecycle.incrementAndGet();
		enabled = true;
		waitingForLogin = false;
		window = new FloatingOverlay(() -> client.isStretchedEnabled() ? client.getRealDimensions()
			: new Dimension(client.getCanvasWidth(), client.getCanvasHeight()), this);
		overlays.add(window);
		mouse.registerMouseListener(window);
		mouse.registerMouseWheelListener(window);
		clock.speed(1, System.nanoTime());
		clock.loop(true);
		filename = "";
		title = "";
		message = "";
		worker = Executors.newSingleThreadExecutor(task ->
		{
			Thread thread = new Thread(task, "Embertide replay");
			thread.setDaemon(true);
			return thread;
		});
		onClient(this::publish);
	}

	public void shutDown()
	{
		enabled = false;
		mouse.unregisterMouseListener(window);
		mouse.unregisterMouseWheelListener(window);
		overlays.remove(window);
		window.close();
		floating = null;
		generation.incrementAndGet();
		lifecycle.incrementAndGet();
		if (loadTask != null)
		{
			loadTask.cancel(true);
		}
		if (worker != null)
		{
			worker.shutdownNow();
		}
		recording = null;
		loading = false;
		clock.load(0, System.nanoTime());
		panel = null;
	}

	/** The Watch section; the sidebar panel adds it on the Swing thread. */
	public JComponent panel()
	{
		WatchPanel created = new WatchPanel(this);
		panel = created;
		onClient(this::publish);
		return created;
	}

	/** The plugin's own folder, the only place recordings are read from. */
	public void folder(Filepath folder) { this.folder = folder; }

	/** The picker supplies the original file name and the readable title on the Swing thread. */
	public void onPin(Predicate<String> isPinned, BiConsumer<String, String> pin)
	{
		this.pinned = isPinned;
		this.pin = pin;
	}

	/** Opens a recording in the plugin's folder by file name. */
	public void load(String name) { load(name, null); }

	/** Only the file name selects a recording. The clip card's title is for display. */
	public void load(String name, String title)
	{
		Filepath where = folder;
		if (where == null)
		{
			notice("The recording folder is not ready yet.");
			return;
		}
		try
		{
			load(name, title, where.joinSegment(name));
		}
		catch (RuntimeException e)
		{
			notice("Could not open recording: " + e.getMessage());
		}
	}

	/** Lists the recordings in the plugin's folder, newest first, and opens the one picked. */
	void choose(Component parent)
	{
		Filepath where = folder;
		if (where == null || worker == null || worker.isShutdown())
		{
			return;
		}
		long epoch = lifecycle.get();
		worker.execute(() ->
		{
			List<RecordingEntry> entries;
			try
			{
				entries = recordings(where).stream().map(name -> RecordingEntry.read(where.joinSegment(name)))
					.collect(Collectors.toList());
			}
			catch (IOException | RuntimeException e)
			{
				notice("Could not list your recordings: " + e.getMessage());
				return;
			}
			SwingUtilities.invokeLater(() ->
			{
				if (!enabled || lifecycle.get() != epoch || where != folder) return;
				if (entries.isEmpty())
				{
					JOptionPane.showMessageDialog(parent, "No saved recordings yet. Play, then stop recording or log out.");
					return;
				}
				RecordingPicker.show(parent, entries, pinned, pin, this::load);
			});
		});
	}

	static List<String> recordings(Filepath folder) throws IOException
	{
		try (Stream<Filepath> files = folder.walk(1))
		{
			return files.filter(f -> f.getFileName().endsWith(MccrFileRecorder.EXTENSION) || f.getFileName().endsWith(".embertide")
				|| f.getFileName().endsWith(".mccr"))
				.filter(Filepath::isFile)
				.map(file -> Map.entry(file.getFileName(), modified(file)))
				.sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
				.map(Map.Entry::getKey)
				.collect(Collectors.toList());
		}
	}

	private static long modified(Filepath file)
	{
		try
		{
			return file.getLastModifiedTime().toMillis();
		}
		catch (IOException e)
		{
			return 0;
		}
	}

	private void load(String name, String title, Filepath file)
	{
		if (!enabled || worker == null || worker.isShutdown())
		{
			return;
		}
		long token = generation.incrementAndGet();
		if (loadTask != null)
		{
			loadTask.cancel(true);
		}
		onClient(() ->
		{
			if (token != generation.get()) return;
			loading = true;
			clock.play(false, System.nanoTime());
			message = "Reading recording…";
			publish();
		});
		loadTask = worker.submit(() ->
		{
			try
			{
				Recording result = new RecordingReader().read(file);
				onClient(() ->
				{
					if (token != generation.get())
					{
						return;
					}
					install(name, title, result);
				});
			}
			catch (Exception e)
			{
				onClient(() ->
				{
					if (token == generation.get())
					{
						loading = false;
						message = "Could not open recording: " + e.getMessage();
						publish();
					}
				});
			}
		});
	}

	private void install(String name, String title, Recording result)
	{
		closeWindow("Recording replaced.");
		recording = result;
		clock.load(result.duration, System.nanoTime());
		filename = name;
		this.title = title == null || title.isBlank() ? name : title;
		loading = false;
		openWindow();
		publish();
	}

	/** Party control is client-thread only. A later local file choice always supersedes an outstanding invitation. */
	public long selection() { return generation.get(); }

	public boolean openParty(PartyClip clip, long selection, boolean pause)
	{
		if (!enabled || client.getGameState() != GameState.LOGGED_IN || !generation.compareAndSet(selection, selection + 1)) return false;
		if (loadTask != null) loadTask.cancel(true);
		install("Party replay", null, clip.recording);
		clock.seek(0, System.nanoTime());
		clock.play(!pause, System.nanoTime());
		publish();
		return true;
	}

	public boolean showing(PartyClip clip)
	{
		return enabled && !loading && floating != null && recording == clip.recording;
	}

	public long controls() { return controls; }
	public double seconds() { return clock.time(); }
	public double speed() { return clock.speed(); }
	public boolean playing() { return clock.playing(); }
	public boolean looping() { return clock.looping(); }

	/** Apply playback only. Every viewer owns their camera and window. */
	public void follow(PartyClip clip, double seconds, double speed, boolean play, boolean loop)
	{
		if (!showing(clip)) return;
		long now = System.nanoTime();
		clock.loop(loop);
		clock.speed(speed, now);
		if (loop && clock.duration() > 0 && play) seconds %= clock.duration();
		if (play != clock.playing() || !play || Math.abs(clock.time() - seconds) > .12)
		{
			clock.seek(seconds, now);
			clock.play(play && seconds < clock.duration(), now);
		}
		publish();
	}

	void toggle()
	{
		onClient(() ->
		{
			if (floating != null && !loading)
			{
				controls++;
				clock.play(!clock.playing(), System.nanoTime());
				publish();
			}
		});
	}

	void seek(double time) { seek(time, false); }
	void scrub(double time) { seek(time, true); }

	private void seek(double time, boolean pause)
	{
		long request = drag.incrementAndGet();
		onClient(() ->
		{
			// Mouse drags can arrive faster than the client thread drains its queue.
			if (pause && request != drag.get()) return;
			if (loading || recording == null || (pause && floating == null))
			{
				return;
			}
			long now = System.nanoTime();
			if (pause)
			{
				clock.play(false, now);
			}
			controls++;
			clock.seek(time, now);
			draw();
			publish();
		});
	}

	void showWindow()
	{
		onClient(() ->
		{
			if (recording != null && !loading && floating == null)
			{
				openWindow();
				publish();
			}
		});
	}

	private void openWindow()
	{
		waitingForLogin = client.getGameState() != GameState.LOGGED_IN;
		if (waitingForLogin)
		{
			message = "Log in to watch the replay.";
			return;
		}
		message = "";
		floating = new FloatingPlayer(client, window, worker);
		clock.play(true, System.nanoTime());
		draw();
	}

	void speed(double speed) { onClient(() -> { controls++; clock.speed(speed, System.nanoTime()); }); }
	void loop(boolean loop) { onClient(() -> { controls++; clock.loop(loop); }); }

	void clear()
	{
		onClient(() ->
		{
			closeWindow("Window closed. Press Show window to resume.");
			publish();
		});
	}

	@Subscribe
	public void onClientTick(ClientTick event)
	{
		if (!enabled)
		{
			return;
		}
		try
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				if (waitingForLogin && !loading)
				{
					openWindow();
					publish();
				}
				if (!loading)
				{
					clock.tick(System.nanoTime());
					draw();
				}
			}
			if (System.nanoTime() >= nextUi)
			{
				publish();
				nextUi = System.nanoTime() + 200_000_000L;
			}
		}
		catch (RuntimeException e)
		{
			LOG.warn("Embertide replay stopped", e);
			closeWindow("Replay stopped: " + e.getClass().getSimpleName() + ". See the RuneLite log.");
			publish();
		}
	}

	private void draw()
	{
		if (floating != null && client.getGameState() == GameState.LOGGED_IN)
		{
			floating.draw(recording, clock);
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			clock.seek(clock.time(), System.nanoTime());
			return;
		}
		if (floating != null && event.getGameState() != GameState.LOADING)
		{
			closeWindow("Window closed. Press Show window to resume.");
		}
		publish();
	}

	private void closeWindow(String notice)
	{
		window.close();
		floating = null;
		waitingForLogin = false;
		clock.play(false, System.nanoTime());
		message = notice;
	}

	private void notice(String text)
	{
		onClient(() ->
		{
			message = text;
			publish();
		});
	}

	private void onClient(Runnable task)
	{
		long epoch = lifecycle.get();
		if (!enabled)
		{
			return;
		}
		clientThread.invokeLater(() ->
		{
			if (!enabled || epoch != lifecycle.get())
			{
				return;
			}
			try
			{
				task.run();
			}
			catch (RuntimeException e)
			{
				LOG.warn("Embertide viewer action failed", e);
				closeWindow("Viewer action failed: " + e.getClass().getSimpleName() + ". See the RuneLite log.");
				publish();
			}
		});
	}

	private void publish()
	{
		WatchPanel current = panel;
		if (current == null)
		{
			return;
		}
		String file = filename, label = title, notice = message;
		String detail = recording == null ? "" : recording.scenes.size() + " recorded scene(s)"
			+ (recording.revision != client.getRevision() ? " · recorded cache " + recording.revision + ", current " + client.getRevision() : "")
			+ (floating != null ? "\n" + floating.status() : "");
		double elapsed = clock.time(), total = clock.duration(), rate = clock.speed();
		boolean looping = clock.looping();
		WatchPanel.View state = floating != null ? WatchPanel.View.WINDOW : waitingForLogin ? WatchPanel.View.WAITING : WatchPanel.View.CLOSED;
		boolean playing = clock.playing(), ready = recording != null, busy = loading;
		SwingUtilities.invokeLater(() ->
		{
			if (enabled && current == panel)
			{
				current.playback(rate, looping);
				current.update(file, label, notice, detail, elapsed, total, playing, ready, busy, state);
			}
		});
	}
}
