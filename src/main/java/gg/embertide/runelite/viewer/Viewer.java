package gg.embertide.runelite.viewer;

import gg.embertide.runelite.EmbertideConfig;
import gg.embertide.runelite.MccrFileRecorder;
import java.awt.Component;
import java.awt.Dimension;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.KeyCode;
import net.runelite.api.MenuAction;
import net.runelite.api.Perspective;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOpened;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.callback.RenderCallbackManager;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Filepath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One recording and playback clock, shared by the floating window and the optional house projection. */
public class Viewer
{
	private static final Logger LOG = LoggerFactory.getLogger(Viewer.class);
	@Inject private Client client;
	@Inject private ClientThread clientThread;
	@Inject private RenderCallbackManager renderCallbacks;
	@Inject private EmbertideConfig config;
	@Inject private OverlayManager overlays;
	@Inject private MouseManager mouse;
	private FloatingOverlay window;
	private FloatingPlayer floating;
	private boolean houseMode, waitingForLogin;
	private volatile boolean enabled;
	private volatile WatchPanel panel;
	private volatile Filepath folder;
	private ExecutorService worker;
	private Future<?> loadTask;
	private final AtomicLong generation = new AtomicLong();
	private final AtomicLong lifecycle = new AtomicLong();
	private final PlaybackClock clock = new PlaybackClock();
	private long controls;
	private ReplayRenderer renderer;
	private HouseIsolation isolation;
	private Recording recording;
	private Recording.Scene selectedScene;
	private Recording.Sample sourceOrigin;
	private boolean house, loading;
	private boolean miniature = true, ground = true, scenery = true;
	private boolean hideSurroundings = true;
	private boolean surroundingMap;
	private boolean allFloors = true;
	private int extraArea = 12;
	private int size = 4, radius = 12, lift = 96, rotation;
	private int baseX, baseY, world;
	private long nextUi;
	private String filename = "", message = "";

	public void startUp()
	{
		lifecycle.incrementAndGet();
		enabled = true;
		miniature = hideSurroundings = true;
		rotation = 0;
		houseMode = waitingForLogin = false;
		window = new FloatingOverlay(() -> client.isStretchedEnabled() ? client.getRealDimensions()
			: new Dimension(client.getCanvasWidth(), client.getCanvasHeight()), this);
		overlays.add(window);
		mouse.registerMouseListener(window);
		mouse.registerMouseWheelListener(window);
		clock.speed(1, System.nanoTime());
		clock.loop(true);
		filename = "";
		message = "";
		worker = Executors.newSingleThreadExecutor(task ->
		{
			Thread thread = new Thread(task, "Embertide replay");
			thread.setDaemon(true);
			return thread;
		});
		renderer = new ReplayRenderer(client);
		readConfig();
		isolation = new HouseIsolation(client, renderCallbacks);
		onClient(() ->
		{
			house = HouseGate.containsHouse(client.getTopLevelWorldView());
			publish();
		});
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
		ReplayRenderer oldRenderer = renderer;
		HouseIsolation oldIsolation = isolation;
		clientThread.invokeLater(() ->
		{
			try
			{
				if (oldRenderer != null)
				{
					oldRenderer.close();
				}
			}
			finally
			{
				if (oldIsolation != null)
				{
					oldIsolation.close();
				}
			}
		});
		recording = null;
		selectedScene = null;
		sourceOrigin = null;
		house = loading = false;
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

	/** Opens a recording in the plugin's folder by file name. */
	public void load(String name)
	{
		Filepath where = folder;
		if (where == null)
		{
			notice("The recording folder is not ready yet.");
			return;
		}
		try
		{
			load(name, where.joinSegment(name));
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
		worker.execute(() ->
		{
			List<String> names;
			try
			{
				names = recordings(where);
			}
			catch (IOException | RuntimeException e)
			{
				notice("Could not list your recordings: " + e.getMessage());
				return;
			}
			SwingUtilities.invokeLater(() ->
			{
				if (names.isEmpty())
				{
					JOptionPane.showMessageDialog(parent, "No saved recordings yet. Play, then stop recording or log out.");
					return;
				}
				JComboBox<String> list = new JComboBox<>(names.toArray(new String[0]));
				if (JOptionPane.showConfirmDialog(parent, list, "Watch a recording", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
				{
					load((String) list.getSelectedItem());
				}
			});
		});
	}

	static List<String> recordings(Filepath folder) throws IOException
	{
		try (Stream<Filepath> files = folder.walk(1))
		{
			return files.filter(f -> f.getFileName().endsWith(MccrFileRecorder.EXTENSION) || f.getFileName().endsWith(".embertide")
				|| f.getFileName().endsWith(".mccr"))
				.sorted(Comparator.comparing(Viewer::modified).reversed()).map(Filepath::getFileName)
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

	private void load(String name, Filepath file)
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
					install(name, result);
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

	private void install(String name, Recording result)
	{
		clearProjection("Recording replaced.");
		renderer.close();
		recording = result;
		clock.load(result.duration, System.nanoTime());
		filename = name;
		loading = false;
		house = HouseGate.containsHouse(client.getTopLevelWorldView());
		houseMode = false;
		openWindow();
		publish();
	}

	/** Party control is client-thread only. A later local file choice always supersedes an outstanding invitation. */
	public long selection() { return generation.get(); }

	public boolean openParty(PartyClip clip, long selection, boolean pause)
	{
		if (!enabled || client.getGameState() != GameState.LOGGED_IN || !generation.compareAndSet(selection, selection + 1)) return false;
		if (loadTask != null) loadTask.cancel(true);
		install("Party replay", clip.recording);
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

	/** Apply playback only. Every viewer owns their camera, panel size and placement. */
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
			if ((floating != null || renderer.placed()) && !loading)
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
		onClient(() ->
		{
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

	void houseMode(boolean selected)
	{
		onClient(() ->
		{
			if (recording == null || loading || houseMode == selected)
			{
				return;
			}
			clearProjection("");
			houseMode = selected;
			if (!selected)
			{
				renderer.close();
				openWindow();
			}
			publish();
		});
	}

	void showWindow()
	{
		onClient(() ->
		{
			if (!houseMode && recording != null && !loading && floating == null)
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
			clearProjection(houseMode ? "Replay cleared." : "Window closed. Press Show window to resume.");
			publish();
		});
	}

	void rotate()
	{
		onClient(() ->
		{
			rotation = (rotation + 1) & 3;
			replace();
		});
	}

	void hideSurroundings(boolean hide)
	{
		onClient(() ->
		{
			hideSurroundings = hide;
			if (!hide)
			{
				isolation.close();
				if (renderer.placed())
				{
					message = "House showing. Clear removes the replay.";
				}
			}
			else if (!isolation.supported())
			{
				message = isolation.problem();
			}
			else if (renderer.placed())
			{
				isolation.hide(client.getTopLevelWorldView().getScene());
				message = "Surroundings hidden. Clear restores the house.";
			}
			publish();
		});
	}

	void miniature(boolean on)
	{
		onClient(() ->
		{
			if (miniature != on)
			{
				miniature = on;
				replace();
			}
			publish();
		});
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (EmbertideConfig.GROUP.equals(event.getGroup()) && event.getKey().startsWith("viewer"))
		{
			onClient(() ->
			{
				readConfig();
				replace();
				publish();
			});
		}
	}

	private void readConfig()
	{
		if (config == null)
		{
			return;
		}
		size = config.viewerWidth();
		radius = config.viewerRadius();
		lift = config.viewerLift();
		surroundingMap = config.viewerWiderArea();
		extraArea = config.viewerExtraArea();
		allFloors = config.viewerAllFloors();
		renderer.objectLimit(config.viewerObjectLimit());
		ground = config.viewerGround();
		scenery = config.viewerScenery();
	}

	void placeHere()
	{
		onClient(() ->
		{
			if (client.getLocalPlayer() != null)
			{
				place(client.getLocalPlayer().getLocalLocation(), true);
			}
		});
	}

	private void place(LocalPoint anchor, boolean newOrigin)
	{
		if (!houseMode || recording == null || loading || client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		WorldView view = client.getTopLevelWorldView();
		house = HouseGate.containsHouse(view);
		if (!house || anchor == null || view == null || anchor.getWorldView() != view.getId())
		{
			message = "Go into your house to place the replay.";
			publish();
			return;
		}
		if (hideSurroundings && !isolation.supported())
		{
			message = isolation.problem();
			publish();
			return;
		}
		Recording.Scene scene = recording.sceneAt(clock.time());
		if (newOrigin || sourceOrigin == null || scene != selectedScene)
		{
			sourceOrigin = scene.origin(clock.time());
		}
		if (sourceOrigin == null)
		{
			clearProjection("This part has no recorded actors. Seek to another moment.");
			publish();
			return;
		}
		renderer.place(scene, sourceOrigin, anchor, view.getPlane(), Perspective.getTileHeight(client, anchor, view.getPlane()),
			miniature, size, radius, rotation, miniature ? lift : 0, surroundingMap, extraArea, allFloors);
		if (hideSurroundings)
		{
			isolation.hide(view.getScene());
		}
		selectedScene = scene;
		baseX = view.getBaseX();
		baseY = view.getBaseY();
		world = client.getWorld();
		message = miniature ? "Miniature placed. Press Play or scrub the timeline." : "Life-size scene placed around you. Press Play or scrub.";
		draw();
		publish();
	}

	private void replace()
	{
		if (renderer.placed())
		{
			place(anchor(), false);
		}
	}

	private LocalPoint anchor()
	{
		Placement p = renderer.placement();
		return new LocalPoint(p.anchorX, p.anchorY, p.worldView);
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
				WorldView view = client.getTopLevelWorldView();
				if (isolation.active() && (isolation.rendererChanged() || view == null || !isolation.matches(view.getScene())))
				{
					clearProjection("Renderer or scene changed. House restored; place the replay again.");
				}
				if (renderer.placed() && (view == null || view.getBaseX() != baseX || view.getBaseY() != baseY
					|| client.getWorld() != world || view.getPlane() != renderer.placement().plane))
				{
					clearProjection("House scene changed. Place the replay again.");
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
			LOG.warn("Embertide projection stopped", e);
			clearProjection("Projection stopped: " + e.getClass().getSimpleName() + ". See the RuneLite log.");
			publish();
		}
	}

	@Subscribe
	public void onBeforeRender(BeforeRender event)
	{
		if (enabled && isolation != null && isolation.frame())
		{
			clearProjection(HouseIsolation.DID_NOT_HIDE);
			publish();
		}
	}

	private void draw()
	{
		if (floating != null)
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				floating.draw(recording, clock);
			}
			return;
		}
		if (recording == null || !renderer.placed() || !house)
		{
			return;
		}
		Recording.Scene now = recording.sceneAt(clock.time());
		Recording.Sample player = now.origin(clock.time());
		if (now != selectedScene || (!allFloors && player != null && sourceOrigin != null && player.plane != sourceOrigin.plane))
		{
			place(anchor(), true);
			return;
		}
		renderer.draw(recording, clock.time(), ground, scenery);
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		house = HouseGate.containsHouse(client.getTopLevelWorldView());
		if (!house && renderer.placed())
		{
			clearProjection("You left your house, so the replay was cleared.");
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
		house = false;
		if (renderer.placed())
		{
			clearProjection("Replay cleared. Place it again in your house.");
		}
		else if (floating != null && event.getGameState() != GameState.LOADING)
		{
			clearProjection("Window closed. Press Show window to resume.");
		}
		publish();
	}

	@Subscribe
	public void onMenuOpened(MenuOpened event)
	{
		if (!houseMode || !house || recording == null || loading)
		{
			return;
		}
		EmbertideConfig.PlaceOption option = config == null ? EmbertideConfig.PlaceOption.SHIFT : config.viewerPlaceOption();
		if (option == EmbertideConfig.PlaceOption.NEVER || option == EmbertideConfig.PlaceOption.SHIFT
			&& !client.isKeyPressed(KeyCode.KC_SHIFT) && !client.isKeyPressed(KeyCode.KC_CONTROL))
		{
			return;
		}
		WorldView view = client.getTopLevelWorldView();
		Tile tile = view == null ? null : view.getSelectedSceneTile();
		if (tile == null)
		{
			return;
		}
		LocalPoint at = tile.getLocalLocation();
		// Index 0 is Cancel at the bottom; 1 sits just above it, so the house's own options keep their places.
		client.createMenuEntry(1).setOption("Place Embertide replay").setTarget("").setType(MenuAction.RUNELITE)
			.setDeprioritized(true).onClick(entry -> place(at, true));
	}

	private void clearProjection(String notice)
	{
		window.close();
		floating = null;
		waitingForLogin = false;
		try
		{
			if (renderer != null)
			{
				renderer.clear();
			}
		}
		finally
		{
			if (isolation != null)
			{
				isolation.close();
			}
			clock.play(false, System.nanoTime());
			selectedScene = null;
			sourceOrigin = null;
			message = notice;
		}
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
				clearProjection("Viewer action failed: " + e.getClass().getSimpleName() + ". See the RuneLite log.");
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
		String file = filename, notice = message;
		String detail = recording == null ? "" : recording.scenes.size() + " recorded scene(s)"
			+ (recording.revision != client.getRevision() ? " · recorded cache " + recording.revision + ", current " + client.getRevision() : "")
			+ (renderer.placed() ? "\n" + renderer.status() : floating != null ? "\n" + floating.status() : "");
		double elapsed = clock.time(), total = clock.duration(), rate = clock.speed();
		boolean looping = clock.looping();
		WatchPanel.View state = houseMode ? (renderer.placed() ? WatchPanel.View.PLACED : WatchPanel.View.HOUSE)
			: floating != null ? WatchPanel.View.WINDOW : waitingForLogin ? WatchPanel.View.WAITING : WatchPanel.View.CLOSED;
		boolean playing = clock.playing(), ready = recording != null, inHouse = house, busy = loading;
		SwingUtilities.invokeLater(() ->
		{
			if (enabled && current == panel)
			{
				current.playback(rate, looping);
				current.update(file, notice, detail, elapsed, total, playing, ready, inHouse, busy, state);
			}
		});
	}
}
