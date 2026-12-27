package gg.embertide.runelite;

import gg.embertide.runelite.viewer.Viewer;
import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WorldView;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.ProjectileMoved;
import net.runelite.api.events.SoundEffectPlayed;
import net.runelite.api.events.AreaSoundEffectPlayed;
import net.runelite.api.events.OverheadTextChanged;
import net.runelite.api.events.StatChanged;
import net.runelite.api.events.DecorativeObjectDespawned;
import net.runelite.api.events.DecorativeObjectSpawned;
import net.runelite.api.events.GameObjectDespawned;
import net.runelite.api.events.GameObjectSpawned;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GroundObjectDespawned;
import net.runelite.api.events.GroundObjectSpawned;
import net.runelite.api.events.ItemDespawned;
import net.runelite.api.events.ItemSpawned;
import net.runelite.api.events.NpcDespawned;
import net.runelite.api.events.NpcSpawned;
import net.runelite.api.events.PlayerDespawned;
import net.runelite.api.events.PlayerSpawned;
import net.runelite.api.events.WallObjectDespawned;
import net.runelite.api.events.WallObjectSpawned;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ClientShutdown;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.chat.ChatColorType;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.input.KeyManager;
import net.runelite.client.party.PartyService;
import net.runelite.client.party.WSClient;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.HotkeyListener;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.Text;
import net.runelite.http.api.loottracker.LootRecordType;

@Slf4j
@PluginDescriptor(
	name = "3D Replay Recorder",
	internalName = "3d-recorder",
	legacyDataDirectory = "embertide",
	description = "Record and watch 3D replays in RuneLite. Save clips, share links and watch together with your party.",
	tags = {"3d", "replay", "recorder", "recording", "clips", "video", "camera", "embertide", "viewer"}
)
public class EmbertidePlugin extends Plugin
{
	@AllArgsConstructor
	static final class SavedFile
	{
		final String name;
		final double seconds;
		/** A clip's title ("Died to Vorkath"); null for a part of a recording. */
		final String title;

		SavedFile(String name, double seconds)
		{
			this(name, seconds, null);
		}
	}

	@RequiredArgsConstructor
	static final class PanelState
	{
		final String headline;
		final String text;
		final String current;
		final List<SavedFile> saved;
		final boolean recording;
		final boolean canToggle;
		/** Whether the panel still asks if recording starts at every login. */
		final boolean askLoginChoice;
		/** Always clip: the clips saved since the plugin started, what it saves, and whether Save a clip can save one now. */
		List<SavedFile> clips = List.of();
		/** The local shortcut, or null. A matching session clip retains its own actions. */
		SavedFile pin;
		boolean canClip;
		/** Seconds a clip keeps before and after what set it off. */
		int clipBefore, clipAfter;
		/** The Embertide account this game uploads to: connected, waiting for the browser, and how full it is. */
		boolean connected, connecting;
		long usedBytes, quotaBytes;
	}

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private ClientToolbar clientToolbar;
	@Inject
	private EventBus eventBus;
	@Inject
	private Viewer viewer;
	@Inject private PartyService partyService;
	@Inject private WSClient partySocket;
	private volatile PartyReplay partyReplay;
	private ExecutorService partyWorker;
	@Inject
	private EmbertideConfig config;
	@Inject
	private Gson gson;
	@Inject
	private ScheduledExecutorService executor;
	/** The plugin's own thread for uploads and account calls; see onNetwork. */
	private volatile ScheduledExecutorService network;
	@Inject
	private ItemManager itemManager;
	@Inject
	private ChatMessageManager chatMessageManager;
	@Inject
	private KeyManager keyManager;
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private okhttp3.OkHttpClient okHttpClient;
	/** Made on the first link asked for. */
	private volatile ClipShare clipShare;
	/** Each clip's link: being made, ready, expired or failed; the ones made are kept in the clips folder. */
	private final ClipLinks links = new ClipLinks();
	/** What the service last said about this game's account; null before it was asked. */
	private volatile ClipShare.Status accountStatus;
	/** Until when the panel waits for the player to connect in their browser, in milliseconds since 1970. */
	private volatile long connectingUntil;
	private final ClipToast toast = new ClipToast(() -> this.nanos.getAsLong());
	private final RecordingLight light = new RecordingLight(this::lightShown, this::lightLabel);
	/** When the clip key last marked a clip, for the light's CLIPPED; -1 for never. */
	private volatile long clippedAt = -1;
	static final long CLIPPED_SHOWN_NANOS = TimeUnit.SECONDS.toNanos(2);

	private EmbertidePanel panel;
	private NavigationButton navigationButton;
	private volatile OsrsCapture capture;
	/** Always clip: recent play in memory, saved as a clip when something the player ticked happens. Client thread. */
	private final ClipBuffers clips = new ClipBuffers(() -> this.nanos.getAsLong(),
		watcher -> new ClipBuffer(watcher, gson, executor), this::clipCapture, this::clipFile, this::clipSaved);
	static final String READY = "Ready to record.";
	private volatile String notice = READY;
	private boolean rediscover = true;
	private SceneIdentity sceneIdentity;
	private volatile Filepath folder;
	private volatile boolean enabled;
	private volatile boolean loggedIn;
	private volatile boolean preparingFolder;
	private volatile boolean manual;
	private volatile boolean continuing;
	private volatile int uiGeneration;
	private volatile OsrsCapture pendingSave;
	private volatile CompletableFuture<Void> save = CompletableFuture.completedFuture(null);
	private volatile boolean handingOff;
	/** Manual stop persists across logins until Start is pressed. */
	private volatile boolean stopped;
	/**
	 * How long a hop or a lost connection keeps the series for the same account. The server keeps a
	 * dropped player in the world for about a minute; five also covers logging back in by hand after
	 * the client gives up reconnecting. A longer break is a new sitting.
	 */
	static final long KEEP_SERIES_NANOS = TimeUnit.MINUTES.toNanos(5);
	private String series;
	private int nextPart;
	/** When a hop or lost connection held the series, or -1. */
	private long heldSince = -1;
	private long heldAccount;
	LongSupplier nanos = System::nanoTime;
	/** Seconds in this series' finished parts. */
	private volatile double earlier;
	private final Map<String, String> pseudonyms = new HashMap<>();
	/** How long a fight lasts after its boss is gone, and the longest one fight is recorded alone. */
	static final long FIGHT_LINGER_NANOS = TimeUnit.SECONDS.toNanos(30), FIGHT_LIMIT_NANOS = TimeUnit.MINUTES.toNanos(30);
	/** The listed boss near now, or within FIGHT_LINGER_NANOS of leaving; null otherwise. */
	private volatile String fight;
	private int fightNpc = -1;
	private long fightSeen, fightStarted;
	/** A fight recorded alone ran past FIGHT_LIMIT_NANOS; it records again once that boss is gone. */
	private boolean fightOverLimit;
	private String fightList;
	private Set<String> fightNames = Set.of();
	private final List<SavedFile> saved = new CopyOnWriteArrayList<>();
	private final List<SavedFile> savedClips = new CopyOnWriteArrayList<>();
	private final RecordingPin pin = new RecordingPin();
	private final HotkeyListener hotkey = new HotkeyListener(() -> config.recordHotkey())
	{
		@Override
		public void hotkeyPressed()
		{
			toggleRecording();
		}
	};
	private final HotkeyListener clipKey = new HotkeyListener(() -> config.clipHotkey())
	{
		@Override
		public void hotkeyPressed()
		{
			clipThat();
		}
	};

	private final HotkeyListener shareKey = new HotkeyListener(() -> config.clipShareHotkey())
	{
		@Override
		public void hotkeyPressed()
		{
			shareLastClip();
		}
	};

	@Provides
	EmbertideConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(EmbertideConfig.class);
	}

	@Override
	protected void startUp()
	{
		enabled = true;
		network = Executors.newSingleThreadScheduledExecutor(task ->
		{
			Thread thread = new Thread(task, "Embertide uploads");
			thread.setDaemon(true);
			return thread;
		});
		loggedIn = client.getGameState() == GameState.LOGGED_IN;
		viewer.startUp();
		viewer.onPin(pin::matches, this::togglePin);
		eventBus.register(viewer);
		partyWorker = Executors.newSingleThreadExecutor(task -> {
			Thread thread = new Thread(task, "Embertide party clips");
			thread.setDaemon(true);
			return thread;
		});
		partyReplay = new PartyReplay(partyService, viewer, new PartyMedia(new ClipShare(this::send, gson), okHttpClient),
			partyWorker, clientThread::invokeLater, text -> toast.show(text, ClipToast.AMBER), this::clipNotice, System::currentTimeMillis);
		partySocket.registerMessage(EmbertideReplayMessage.class);
		keyManager.registerKeyListener(hotkey);
		keyManager.registerKeyListener(clipKey);
		keyManager.registerKeyListener(shareKey);
		overlayManager.add(light);
		overlayManager.add(toast);
		prepareFolder();
		int generation = ++uiGeneration;
		SwingUtilities.invokeLater(() ->
		{
			if (!enabled || generation != uiGeneration) { return; }
			panel = new EmbertidePanel(this);
			navigationButton = NavigationButton.builder()
				.tooltip("Embertide")
				.icon(icon())
				.priority(7)
				.panel(panel)
				.build();
			clientToolbar.addNavigation(navigationButton);
		});
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			clientThread.invokeLater(this::beginCapture);
		}
	}

	@Override
	protected void shutDown()
	{
		enabled = false;
		continuing = false;
		keyManager.unregisterKeyListener(hotkey);
		keyManager.unregisterKeyListener(clipKey);
		keyManager.unregisterKeyListener(shareKey);
		overlayManager.remove(light);
		overlayManager.remove(toast);
		++uiGeneration;
		EmbertidePanel closingPanel = panel;
		NavigationButton closingButton = navigationButton;
		SwingUtilities.invokeLater(() ->
		{
			if (closingButton != null) { clientToolbar.removeNavigation(closingButton); }
			if (closingPanel != null) { closingPanel.dispose(); }
		});
		clientThread.invoke(() ->
		{
			clips.stop("plugin stopped");
			endCapture("plugin stopped", false);
		});
		PartyReplay ending = partyReplay;
		partyReplay = null;
		ExecutorService worker = partyWorker;
		clientThread.invoke(() -> {
			ending.close();
			worker.shutdown();
		});
		partySocket.unregisterMessage(EmbertideReplayMessage.class);
		eventBus.unregister(viewer);
		viewer.shutDown();
		ScheduledExecutorService closing = network;
		network = null;
		if (closing != null) { closing.shutdownNow(); }
	}

	/**
	 * Uploads and account calls run on the plugin's own thread, not RuneLite's shared worker: a large clip would hold
	 * up every other plugin on it. Nothing runs once the plugin is stopped.
	 */
	private void onNetwork(Runnable task)
	{
		ScheduledExecutorService on = network;
		if (on != null) { on.execute(task); }
	}

	private void onNetworkLater(Runnable task, long seconds)
	{
		ScheduledExecutorService on = network;
		if (on != null) { on.schedule(task, seconds, TimeUnit.SECONDS); }
	}

	Viewer viewer()
	{
		return viewer;
	}

	PartyReplay partyReplay() { return partyReplay; }

	void shareParty(PartyReplay.Audience confirmed, String name)
	{
		PartyReplay replay = partyReplay;
		Filepath from = folder;
		if (replay == null || from == null) return;
		clientThread.invokeLater(() -> {
			if (replay == partyReplay && (savedClips.stream().anyMatch(clip -> clip.name.equals(name))
				|| saved.stream().anyMatch(part -> part.name.equals(name))))
			{
				replay.share(confirmed, from.joinSegment(name));
			}
		});
	}

	void partyAction(PartyReplay.View view, Boolean follow)
	{
		PartyReplay replay = partyReplay;
		if (replay == null) return;
		clientThread.invokeLater(() -> {
			if (replay != partyReplay) return;
			if (follow == null) replay.stop(view);
			else replay.watch(view, follow);
		});
	}

	@Subscribe
	public void onEmbertideReplayMessage(EmbertideReplayMessage message)
	{
		PartyReplay replay = partyReplay;
		if (replay == null) return;
		clientThread.invokeLater(() -> {
			if (replay == partyReplay) replay.receive(message);
		});
	}

	@Subscribe
	public void onPluginMessage(PluginMessage message)
	{
		if (!"3d-recorder".equals(message.getNamespace()) || !"clip".equals(message.getName())) { return; }
		PluginClipRequests requests = clips.pluginRequests();
		if (requests == null || !enabled || !loggedIn || !config.clipPlugins()) { return; }
		long now = nanos.getAsLong();
		ClipTriggers.Trigger trigger = requests.accept(message.getData(), now);
		if (trigger == null) { return; }
		clientThread.invoke(() ->
		{
			if (requests == clips.pluginRequests() && enabled && loggedIn && config.clipPlugins() && clips.running())
			{
				clips.queue(trigger, now);
			}
		});
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		loggedIn = event.getGameState() == GameState.LOGGED_IN;
		if (loggedIn && clips.hopping() && clips.resumeHop(accountKey()))
		{
			// Even a hop to the same surface tile replaces the actors and scenery.
			changeScene();
		}
		forAllCaptures(c -> c.gameState(event.getGameState().name()));
		switch (event.getGameState())
		{
			case LOADING:
				forAllCaptures(c -> c.loading(true));
				clips.rediscover();
				rediscover = true;
				break;
			case LOGGED_IN:
				forAllCaptures(c -> c.loading(false));
				clips.rediscover();
				rediscover = true;
				if (heldSince >= 0)
				{
					long account = client.getAccountHash();
					if (account == -1 || account != heldAccount || nanos.getAsLong() - heldSince > KEEP_SERIES_NANOS)
					{
						series = null;
					}
					heldSince = -1;
				}
				if (capture == null)
				{
					beginCapture();
				}
				else if (!SceneIdentity.of(client.getTopLevelWorldView()).equals(sceneIdentity))
				{
					changeScene();
				}
				break;
			case LOGIN_SCREEN:
				clips.stop("logged out");
				continuing = false;
				endCapture("logged out", config.openStudioOnLogout());
				// A logout ends the sitting; a drop that fell back to this screen waits for the next login.
				if (heldSince < 0)
				{
					series = null;
				}
				break;
			case HOPPING:
			case CONNECTION_LOST:
				// The next part starts on arrival; LOGGED_IN decides whether it continues this series.
				if (event.getGameState() == GameState.HOPPING) { clips.beginHop(config.clipAfter()); }
				else { clips.stop("logged out"); }
				endCapture("logged out", false);
				if (series != null && heldSince < 0)
				{
					heldSince = nanos.getAsLong();
					heldAccount = client.getAccountHash();
				}
				break;
			default:
				break;
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		loggedIn = client.getGameState() == GameState.LOGGED_IN;
		watchFights();
		tickClips();
		OsrsCapture current = capture;
		if (current != null && config.fightsOnly() && (fight == null || fightOverLimit))
		{
			endCapture(fight == null ? "fight over" : "fight limit", false);
			series = null;
			return;
		}
		if (current == null)
		{
			if (wantsRecording())
			{
				beginCapture();
			}
			current = capture;
			if (current == null) { return; }
		}
		if (!SceneIdentity.of(client.getTopLevelWorldView()).equals(sceneIdentity))
		{
			changeScene();
			current = capture;
			if (current == null) { return; }
		}
		if (current.exhausted())
		{
			endCapture(current.reason(), false);
			beginCapture();
			current = capture;
			if (current == null) { return; }
		}
		if (!current.recording())
		{
			return;
		}
		boolean opening = rediscover;
		if (current.tick(rediscover)) { rediscover = false; }
		if (opening)
		{
			current.clientTick();
		}
	}

	@Subscribe
	public void onClientTick(ClientTick event)
	{
		PartyReplay replay = partyReplay;
		if (replay != null) replay.tick();
		OsrsCapture current = capture;
		if (current != null && current.recording() && !rediscover && client.getGameState() == GameState.LOGGED_IN)
		{
			current.clientTick();
		}
		if (client.getGameState() == GameState.LOGGED_IN) { clips.clientTick(); }
	}

	/** Always clip, once a game tick: which kinds the player ticked, and whether there is anywhere to save a clip. */
	private void tickClips()
	{
		ClipTriggers.Wanted wanted = new ClipTriggers.Wanted(config.clipDeaths(), config.clipDrops() && config.recordMoments(),
			config.clipDropValue(), config.clipLevels(), config.clipPets() && config.recordMoments(),
			config.clipKills() && config.recordMoments(), config.clipPlugins());
		boolean available = enabled && folder != null && wanted.any();
		if (available && clips.hopping()) { return; }
		boolean can = available && loggedIn;
		if (can && clips.running() && !SceneIdentity.of(client.getTopLevelWorldView()).equals(sceneIdentity))
		{
			// Before the captures in memory tick: with no recording running, nothing else would tell them.
			changeScene();
		}
		clips.tick(can, wanted, config.clipBefore(), config.clipAfter());
	}

	/** A capture into memory for Always clip, started; null before there is a player and a scene. */
	private OsrsCapture clipCapture(ClipBuffer buffer)
	{
		Player me = client.getLocalPlayer();
		WorldView view = client.getTopLevelWorldView();
		if (me == null || view == null) { return null; }
		if (sceneIdentity == null) { sceneIdentity = SceneIdentity.of(view); }
		OsrsCapture next = new OsrsCapture(client, buffer, config, SceneIdentity.of(view).dimension(), me.getName(), client.getWorld(),
			UUID.randomUUID().toString(), 1, new HashMap<>(), ClipBuffers.MAX_CLIP_S);
		next.session().clock(nanos, Instant::now);
		next.account(accountKey());
		next.start();
		return next;
	}

	/** The file a kept clip is saved to, named after what set it off. */
	private Recorder clipFile(String fileTag)
	{
		Filepath into = folder;
		if (into == null) { return null; }
		return new MccrFileRecorder(gson, into, () ->
		{
			Player who = client.getLocalPlayer();
			return fileStem(who == null ? null : who.getName(), "clip-" + fileTag);
		}, executor);
	}

	/** State changes and actor spawns reach both the full recording and the rolling clips, even before a scene opens. */
	private void forAllCaptures(Consumer<OsrsCapture> event)
	{
		OsrsCapture current = capture;
		if (current != null) { event.accept(current); }
		clips.all(event);
	}

	/** Events tied to a scene must wait for each capture to finish loading its own baseline. */
	private void forSceneCaptures(Consumer<OsrsCapture> event)
	{
		OsrsCapture current = capture;
		if (current != null && !rediscover) { event.accept(current); }
		clips.each(event);
	}

	@Subscribe
	public void onNpcSpawned(NpcSpawned event)
	{
		forAllCaptures(c -> c.actorSpawned(event.getNpc()));
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned event)
	{
		forAllCaptures(c -> c.actorDespawned(event.getNpc()));
	}

	@Subscribe
	public void onPlayerSpawned(PlayerSpawned event)
	{
		forAllCaptures(c -> c.actorSpawned(event.getPlayer()));
	}

	@Subscribe
	public void onPlayerDespawned(PlayerDespawned event)
	{
		forAllCaptures(c -> c.actorDespawned(event.getPlayer()));
	}

	@Subscribe
	public void onOverheadTextChanged(OverheadTextChanged event)
	{
		Actor actor = event.getActor();
		if (!config.recordOverheadText() || !(actor instanceof NPC) || !config.trackNpcs())
		{
			return;
		}
		forSceneCaptures(c -> c.overhead(actor, event.getOverheadText(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event)
	{
		forSceneCaptures(c -> c.hitsplat(event.getActor(), event.getHitsplat(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onProjectileMoved(ProjectileMoved event)
	{
		forSceneCaptures(c -> c.projectile(event.getProjectile(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onSoundEffectPlayed(SoundEffectPlayed event)
	{
		forSceneCaptures(c -> c.sound(event.getSoundId(), event.getDelay(), event.getSource(), null, null, null, client.getLocalPlayer()));
	}

	@Subscribe
	public void onAreaSoundEffectPlayed(AreaSoundEffectPlayed event)
	{
		forSceneCaptures(c -> c.sound(event.getSoundId(), event.getDelay(), event.getSource(), event.getSceneX(), event.getSceneY(), event.getRange(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onActorDeath(ActorDeath event)
	{
		forSceneCaptures(c -> c.actorDied(event.getActor(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		forSceneCaptures(c -> c.click(event.getMenuEntry(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onStatChanged(StatChanged event)
	{
		forAllCaptures(c -> c.statChanged(event.getSkill(), event.getLevel(), event.getXp(), event.getBoostedLevel()));
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		Player me = client.getLocalPlayer();
		if (me == null)
		{
			return;
		}
		forAllCaptures(c -> chatMessage(c, event, me));
	}

	private void chatMessage(OsrsCapture current, ChatMessage event, Player me)
	{
		// The chatbox as the game showed it, with Record the game interface on; kinds are filtered there.
		String sender = event.getName() == null ? "" : Text.removeTags(event.getName());
		current.chatbox(event.getType(), sender, event.getMessage(), me.getName() != null && sender.equalsIgnoreCase(Text.removeTags(me.getName())));
		if (event.getType() == ChatMessageType.GAMEMESSAGE || event.getType() == ChatMessageType.SPAM)
		{
			// Allowlisted kinds only.
			if (config.recordMoments())
			{
				current.gameMessage(GameMessages.match(event.getType(), event.getMessage()));
			}
			return;
		}
		if (!config.recordOwnChat() || event.getType() != ChatMessageType.PUBLICCHAT)
		{
			return;
		}
		if (!Text.removeTags(event.getName()).equalsIgnoreCase(Text.removeTags(me.getName())))
		{
			return;
		}
		current.ownChat(Text.removeTags(event.getMessage()), me.getName());
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event)
	{
		if ((capture == null && !clips.running()) || !config.recordMoments())
		{
			return;
		}
		NPC npc = event.getNpc();
		List<int[]> items = priced(event.getItems());
		forAllCaptures(c -> c.loot("npc", npc == null ? null : npc.getName(), npc, items));
	}

	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		// NPC kills arrive via NpcLootReceived.
		if ((capture == null && !clips.running()) || !config.recordMoments() || event.getType() == null
			|| event.getType() == LootRecordType.NPC)
		{
			return;
		}
		String kind = event.getType().name().toLowerCase(Locale.ROOT);
		// Never record another player's name.
		String name = "player".equals(kind) ? null : event.getName();
		List<int[]> items = priced(event.getItems());
		forAllCaptures(c -> c.loot(kind, name, null, items));
	}

	/** [item id, quantity, GE price each]; client thread. */
	private List<int[]> priced(Collection<ItemStack> items)
	{
		List<int[]> out = new ArrayList<>();
		if (items == null)
		{
			return out;
		}
		for (ItemStack stack : items)
		{
			long each = itemManager.getItemPrice(itemManager.canonicalize(stack.getId()));
			out.add(new int[]{stack.getId(), stack.getQuantity(), (int) Math.min(each, Integer.MAX_VALUE)});
		}
		return out;
	}

	@Subscribe
	public void onGameObjectSpawned(GameObjectSpawned event)
	{
		objectChanged(event.getTile(), event.getGameObject(), true);
	}

	@Subscribe
	public void onGameObjectDespawned(GameObjectDespawned event)
	{
		objectChanged(event.getTile(), event.getGameObject(), false);
	}

	@Subscribe
	public void onWallObjectSpawned(WallObjectSpawned event)
	{
		objectChanged(event.getTile(), event.getWallObject(), true);
	}

	@Subscribe
	public void onWallObjectDespawned(WallObjectDespawned event)
	{
		objectChanged(event.getTile(), event.getWallObject(), false);
	}

	@Subscribe
	public void onGroundObjectSpawned(GroundObjectSpawned event)
	{
		objectChanged(event.getTile(), event.getGroundObject(), true);
	}

	@Subscribe
	public void onGroundObjectDespawned(GroundObjectDespawned event)
	{
		objectChanged(event.getTile(), event.getGroundObject(), false);
	}

	@Subscribe
	public void onDecorativeObjectSpawned(DecorativeObjectSpawned event)
	{
		objectChanged(event.getTile(), event.getDecorativeObject(), true);
	}

	@Subscribe
	public void onDecorativeObjectDespawned(DecorativeObjectDespawned event)
	{
		objectChanged(event.getTile(), event.getDecorativeObject(), false);
	}

	@Subscribe
	public void onItemSpawned(ItemSpawned event)
	{
		if (client.getGameState() != GameState.LOGGED_IN) { return; }
		forSceneCaptures(c -> c.itemChanged(event.getTile(), event.getItem(), true));
	}

	@Subscribe
	public void onItemDespawned(ItemDespawned event)
	{
		if (client.getGameState() != GameState.LOGGED_IN) { return; }
		forSceneCaptures(c -> c.itemChanged(event.getTile(), event.getItem(), false));
	}

	private void objectChanged(Tile tile, TileObject object, boolean spawned)
	{
		// Scene-load spawns are included in the next baseline rather than emitted as transitions.
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		forSceneCaptures(c -> c.objectChanged(tile, object, spawned));
	}

	@Subscribe
	public void onClientShutdown(ClientShutdown event)
	{
		enabled = false;
		clips.stop("client closed");
		event.waitFor(endCapture("client closed", false));
	}

	/** Folder migration can touch disk, so it runs on RuneLite's worker. */
	private synchronized void prepareFolder()
	{
		if (preparingFolder || folder != null) { return; }
		preparingFolder = true;
		notice = "Preparing the recording folder…";
		executor.execute(() ->
		{
			try
			{
				Filepath into = getPluginDirectory();
				try { pin.read(into, gson); }
				catch (IOException | RuntimeException e) { log.warn("Could not read the pinned recording", e); }
				folder = into;
				viewer.folder(into);
				readLinks(folder);
				refreshAccount();
				notice = READY;
			}
			catch (IOException | RuntimeException e)
			{
				notice = "Could not prepare the recording folder: " + rootMessage(e)
					+ "\nPress Start recording to retry.";
			}
			finally { preparingFolder = false; }
		});
	}

	String folderPath()
	{
		return folder == null ? "The recording folder is not ready yet." : folder.toString();
	}

	boolean canRecover()
	{
		return saveFailed(pendingSave);
	}

	private static boolean saveFailed(OsrsCapture pending)
	{
		return pending != null && pending.recorder().state() == Recorder.State.FAILED;
	}

	void retrySave()
	{
		clientThread.invoke(() ->
		{
			if (canRecover())
			{
				handingOff = true;
				watchSave(pendingSave, pendingSave.recorder().finish());
			}
		});
	}

	void discardSave()
	{
		clientThread.invoke(() ->
		{
			if (canRecover())
			{
				((MccrFileRecorder) pendingSave.recorder()).discard();
				pendingSave = null;
				save = CompletableFuture.completedFuture(null);
				notice = "Unsaved recording discarded.";
			}
		});
	}

	/** The side panel's button and the hotkey: nothing while the button is greyed out. */
	void toggleRecording()
	{
		PanelState state = panelState();
		if (!state.canToggle)
		{
			return;
		}
		if (state.recording)
		{
			stopRecording();
		}
		else
		{
			startRecording();
		}
	}

	void startRecording()
	{
		stopped = false;
		manual = true;
		if (folder == null) { prepareFolder(); }
		clientThread.invoke(() ->
		{
			if (capture == null && client.getGameState() == GameState.LOGGED_IN)
			{
				beginCapture();
			}
		});
	}

	void stopRecording()
	{
		stopped = true;
		manual = false;
		continuing = false;
		clientThread.invoke(() -> endCapture("stopped by you", false));
	}

	PanelState panelState()
	{
		OsrsCapture current = capture;
		List<SavedFile> files = new ArrayList<>(saved);
		StringBuilder text = new StringBuilder();
		if (current == null)
		{
			OsrsCapture pending = pendingSave;
			boolean recover = saveFailed(pending);
			boolean resume = resumes();
			text.append(handingOff ? "Saving your recording." + (resume ? " Recording resumes after it is saved." : "")
				: recover ? "Recording paused. The unsaved part is kept as a .partial file.\n\n"
					+ pending.recorder().error() + "\n\nRetry saving, or discard it."
				// Logged out, "Ready to record" would contradict the line that says to log in first.
				: stopped || (!loggedIn && READY.equals(notice)) ? "" : notice);
			boolean in = loggedIn;
			if (in && !stopped && !recover && !handingOff && config.fightsOnly() && fight == null)
			{
				text.append("\n\nRecording starts when one of your bosses is near.");
			}
			if (!in)
			{
				text.append(resume ? "\n\nLog in to the game to start recording." : "\n\nAfter you log in to the game, press Start recording.");
			}
			return withClips(new PanelState(handingOff ? "Saving…" : "Not recording", text.toString().trim(), "", files, handingOff && resume,
				in && !recover && (pending == null || handingOff), !config.loginChoiceMade()));
		}
		// The headline carries the time, so only the capture's other states are repeated here.
		String line = current.status();
		if (!line.startsWith("Recording"))
		{
			text.append(line).append("\n\n");
		}
		Recorder recorder = current.recorder();
		if (recorder.state() == Recorder.State.FAILED)
		{
			text.append("Cannot save: ").append(recorder.error());
		}
		boolean recording = current.recording();
		String headline = recording ? "Recording · " + clock(earlier + current.seconds()) : "Not recording";
		return withClips(new PanelState(headline, text.toString().trim(), fileName(recorder, ""), files, recording, recording, !config.loginChoiceMade()));
	}

	private PanelState withClips(PanelState state)
	{
		state.clips = new ArrayList<>(savedClips);
		state.pin = pin.promote(state.clips);
		state.canClip = clips.running();
		state.clipBefore = config.clipBefore();
		state.clipAfter = config.clipAfter();
		ClipShare.Status account = accountStatus;
		state.connected = account != null && account.connected;
		state.connecting = connectingUntil > System.currentTimeMillis();
		state.usedBytes = account == null ? 0 : account.usedBytes;
		state.quotaBytes = account == null ? 0 : account.quotaBytes;
		return state;
	}

	void togglePin(String name, String title)
	{
		Filepath into = folder;
		if (!enabled || into == null) { return; }
		SavedFile next = pin.matches(name) ? null : new SavedFile(name, secondsOf(name), title);
		executor.execute(() ->
		{
			try
			{
				pin.save(into, gson, next);
				toast.show(next == null ? "Recording unpinned" : "Pinned to Recent clips", ClipToast.GREEN);
			}
			catch (IOException | RuntimeException e)
			{
				log.warn("Could not update the pinned recording", e);
				toast.show("Could not update Recent clips", RecordingLight.RED);
			}
		});
	}

	/** A clip's file is written: listed in the panel, and said in the game's chat unless the player turned that off. */
	private void clipSaved(ClipTriggers.Trigger trigger, Recorder file, double seconds)
	{
		// A clip from the hotkey has no event to name it; the time tells one from the next.
		String title = trigger.title;
		if ("clip_key".equals(trigger.reason)) { title = "Clip · " + java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")); }
		String name = fileName(file, title);
		savedClips.add(new SavedFile(name, seconds, title));
		if (config.clipShareEvery()) { shareClip(name, title, true); }
		clipNotice("Clip saved: " + title, " (" + name + ")");
	}

	/** Only the panel offers an explicit upload to replace a link the service no longer recognizes. */
	void shareClip(String name, String title)
	{
		shareClip(name, title, false, true);
	}

	/** Upload the newest clip, or copy its existing link. */
	void shareLastClip()
	{
		List<SavedFile> clips = savedClips;
		if (clips.isEmpty())
		{
			toast.show("No clip to share yet", ClipToast.AMBER);
			return;
		}
		SavedFile last = clips.get(clips.size() - 1);
		shareClip(last.name, last.title, false);
	}

	/** Inspect the saved clip off the game and Swing threads. Only an approved upload goes to onNetwork. */
	void shareClip(String name, String title, boolean auto)
	{
		shareClip(name, title, auto, false);
	}

	private void shareClip(String name, String title, boolean auto, boolean replace)
	{
		Filepath from = folder;
		if (!enabled || from == null || name == null) { return; }
		ClipLinks.State existing = links.existingOrBegin(name, System.currentTimeMillis(), replace);
		if (existing != null)
		{
			if (existing.kind == ClipLinks.Kind.READY || existing.kind == ClipLinks.Kind.EXPIRED) { copyExistingLink(name, title); }
			else if (existing.kind == ClipLinks.Kind.UNAVAILABLE) { unavailableLink(); }
			return;
		}
		int generation = uiGeneration;
		executor.execute(() ->
		{
			try (InputStream in = from.joinSegment(name).openInputStream())
			{
				boolean screen = ClipShare.holdsScreen(in, gson);
				if (!enabled || generation != uiGeneration) { links.cancel(name); return; }
				boolean confirm = !config.clipShareAgreed() || config.clipShareAlwaysAsk();
				if (screen && (!auto || confirm) && config.clipShareAsk())
				{
					askUpload(name, ClipLinks.Screen.ASK);
					return;
				}
				boolean include = screen && config.clipShareScreen();
				if (confirm) { askUpload(name, include ? ClipLinks.Screen.INCLUDE : ClipLinks.Screen.OMIT); }
				else { queueUpload(from, name, title, include); }
			}
			catch (IOException | RuntimeException e)
			{
				failedLink(name, title, e);
			}
		});
	}

	private void askUpload(String name, ClipLinks.Screen screen)
	{
		links.asking(name, screen);
		toast.show("Confirm the upload in the Embertide panel", ClipToast.AMBER);
		SwingUtilities.invokeLater(() ->
		{
			if (enabled && navigationButton != null && linkState(name).kind == ClipLinks.Kind.ASKING)
			{
				clientToolbar.openPanel(navigationButton);
				panel.showUploads();
			}
		});
	}

	/** A null answer cancels. Remembering the interface choice never disables upload confirmation. */
	void answerLink(String name, String title, Boolean screen, boolean remember)
	{
		Filepath from = folder;
		ClipLinks.State prompt = linkState(name);
		if (prompt.kind != ClipLinks.Kind.ASKING) { return; }
		if (screen == null || from == null)
		{
			links.cancel(name);
			toast.show("Upload cancelled", ClipToast.AMBER);
			return;
		}
		if (remember && prompt.screen == ClipLinks.Screen.ASK)
		{
			config.setClipShareScreen(screen);
			config.setClipShareAsk(false);
		}
		agreeToUploads();
		queueUpload(from, name, title, screen);
	}

	private void queueUpload(Filepath from, String name, String title, boolean screen)
	{
		links.uploading(name, 0);
		toast.hold("Uploading clip…", ClipToast.AMBER);
		onNetwork(() ->
		{
			try { uploadClip(from, name, title, readClip(from, name), screen); }
			catch (IOException | RuntimeException e) { failedLink(name, title, e); }
		});
	}

	boolean uploadAgreed()
	{
		return config.clipShareAgreed();
	}

	void agreeToUploads()
	{
		config.setClipShareAgreed(true);
	}

	/** Turning on Upload every clip shows the upload warning in RuneLite's settings. */
	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (EmbertideConfig.GROUP.equals(event.getGroup()) && "clipShareEvery".equals(event.getKey()) && "true".equals(event.getNewValue()))
		{
			agreeToUploads();
		}
	}

	private static byte[] readClip(Filepath from, String name) throws java.io.IOException
	{
		try (java.io.InputStream in = from.joinSegment(name).openInputStream())
		{
			return in.readAllBytes();
		}
	}

	/** Upload a clip as it is or without the player's screen, keep its link and copy it. Off the client thread. */
	private void uploadClip(Filepath from, String name, String title, byte[] file, boolean screen) throws java.io.IOException
	{
		if (!screen) { file = ClipShare.withoutScreen(file, gson); }
		ClipShare share = share(from);
		double seconds = secondsOf(name);
		ClipShare.Link link = share.upload(file, title, name, seconds,
			percent ->
			{
				links.uploading(name, percent);
				toast.hold("Uploading clip… " + percent + "%", ClipToast.AMBER);
			});
		links.ready(new ClipLinks.Kept(name, title, seconds, link.url, link.expiresAt, link.recordingId, link.ownerKey));
		keepLinks(from);
		copyLink(link.url, title);
		if (share.connected()) { refreshAccount(); }
		else { accountStatus = null; }
	}

	/** The uploader, made once, with this game's device key kept in the plugin's folder between sessions. */
	private synchronized ClipShare share(Filepath from)
	{
		ClipShare share = clipShare;
		if (share == null)
		{
			Filepath kept = from.joinSegment(DEVICE_FILE);
			ClipShare.Devices devices = new ClipShare.Devices()
			{
				@Override
				public String load()
				{
					if (!kept.exists()) { return null; }
					try (java.io.InputStream in = kept.openInputStream())
					{
						String token = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
						return token.isEmpty() ? null : token;
					}
					catch (java.io.IOException e) { return null; }
				}

				@Override
				public void save(String token)
				{
					try
					{
						if (token == null) { kept.deleteIfExists(); return; }
						try (java.io.OutputStream out = kept.openOutputStream()) { out.write(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
					}
					catch (java.io.IOException e) { log.warn("Could not keep this game's Embertide key", e); }
				}
			};
			clipShare = share = new ClipShare(this::send, gson, devices);
		}
		return share;
	}

	/** This game's key for Embertide, in the plugin's folder; it never leaves this computer but to Embertide. */
	static final String DEVICE_FILE = "embertide-device.key";

	/** Ask whether this game is connected, off the client thread, if it has ever spoken to Embertide. */
	void refreshAccount()
	{
		Filepath from = folder;
		if (from == null || !from.joinSegment(DEVICE_FILE).exists()) { return; }
		onNetwork(() ->
		{
			try
			{
				ClipShare.Status status = share(from).status();
				accountStatus = status;
				if (status.connected && connectingUntil > 0)
				{
					connectingUntil = 0;
					toast.show("Connected to Embertide", ClipToast.GREEN);
				}
			}
			catch (java.io.IOException | RuntimeException e) { log.debug("Could not read this game's Embertide account", e); }
		});
	}

	/**
	 * Connect to Embertide: a one-time code opens embertide.gg/connect in the browser, where the player signs in and
	 * confirms; the panel asks every few seconds, for ten minutes, until it is connected.
	 */
	void connectAccount()
	{
		Filepath from = folder;
		if (from == null) { return; }
		onNetwork(() ->
		{
			try
			{
				String code = share(from).connectCode();
				LinkBrowser.browse(ClipShare.SITE + "/connect#code=" + code);
				connectingUntil = System.currentTimeMillis() + 10 * 60_000L;
				toast.show("Confirm in your browser to connect", ClipToast.AMBER);
				pollAccount(from);
			}
			catch (java.io.IOException | RuntimeException e)
			{
				String why = e.getMessage() == null ? "something went wrong." : e.getMessage();
				toast.show("Could not connect: " + why, RecordingLight.RED);
				say("Could not connect to Embertide: ", why);
			}
		});
	}

	private void pollAccount(Filepath from)
	{
		if (connectingUntil <= System.currentTimeMillis()) { return; }
		onNetworkLater(() ->
		{
			try
			{
				ClipShare.Status status = share(from).status();
				accountStatus = status;
				if (status.connected)
				{
					connectingUntil = 0;
					toast.show("Connected to Embertide", ClipToast.GREEN);
					return;
				}
			}
			catch (java.io.IOException | RuntimeException e) { log.debug("Could not read this game's Embertide account", e); }
			pollAccount(from);
		}, 5);
	}

	/** Stop uploading to the account from this game: a new key, and guest links again. */
	void disconnectAccount()
	{
		ClipShare share = clipShare;
		if (share != null) { share.disconnect(); }
		else
		{
			Filepath from = folder;
			if (from != null) { share(from).disconnect(); }
		}
		accountStatus = null;
		connectingUntil = 0;
		toast.show("Disconnected. Remove it from Connected games on embertide.gg too.", ClipToast.AMBER);
	}

	/** A clip's kept link, for its row: whether only its uploader can save or delete it. */
	ClipLinks.Kept keptLink(String name)
	{
		return links.kept(name);
	}

	/** Open a guest link as its uploader, where the page offers to save the clip to their account. */
	void saveToAccount(String name)
	{
		ClipLinks.Kept link = links.kept(name);
		if (link != null && link.ownerKey != null) { LinkBrowser.browse(link.ownLink()); }
	}

	/** Take a guest link's clip down now; its link stops working. */
	void deleteLink(String name, String title)
	{
		Filepath from = folder;
		ClipLinks.Kept link = links.kept(name);
		if (from == null || link == null || link.ownerKey == null || link.recordingId == null) { return; }
		onNetwork(() ->
		{
			try
			{
				ClipLinks.Kept saved = share(from).removeGuestLink(link);
				if (saved != null)
				{
					links.checked(link, saved);
					keepLinks(from);
					toast.show("This link is still on. Turn it off in your account.", ClipToast.AMBER);
					return;
				}
				links.forget(name);
				keepLinks(from);
				toast.show("Link deleted", ClipToast.GREEN);
			}
			catch (java.io.IOException | RuntimeException e)
			{
				String why = e.getMessage() == null ? "something went wrong." : e.getMessage();
				toast.show("Could not delete: " + why, RecordingLight.RED);
				say("Could not delete the link to " + title + ": ", why);
			}
		});
	}

	private void failedLink(String name, String title, Exception e)
	{
		log.warn("Could not upload a clip", e);
		String why = e.getMessage() == null ? "something went wrong." : e.getMessage();
		links.failed(name, why);
		toast.show("Upload failed: " + why, RecordingLight.RED);
		say("Could not upload " + title + ": ", why);
	}

	/** Where a clip's link is, for its row in the panel. */
	ClipLinks.State linkState(String name)
	{
		return links.state(name, System.currentTimeMillis());
	}

	/** Open a clip's link in the browser, as whoever gets it would. */
	void openLink(String name)
	{
		ClipLinks.State state = linkState(name);
		if (state.kind == ClipLinks.Kind.READY) { LinkBrowser.browse(state.url); }
	}

	private void unavailableLink()
	{
		toast.show("Link unavailable. Choose Upload again in the panel to make a new one.", ClipToast.AMBER);
	}

	/** A saved link may have changed on the website. Checking it must never re-publish a clip. */
	void copyExistingLink(String name, String title)
	{
		Filepath from = folder;
		if (from == null || !enabled) { return; }
		ClipLinks.Kept link = links.verifying(name);
		if (link == null) { return; }
		int generation = uiGeneration;
		toast.hold("Checking link…", ClipToast.AMBER);
		onNetwork(() ->
		{
			ClipLinks.Kept checked;
			try { checked = share(from).checkLink(link); }
			catch (IOException | RuntimeException e)
			{
				// The request can contain the viewer URL. Do not log the exception or discard a possibly valid link.
				links.cancel(name);
				toast.show("Could not check the link. Try again.", ClipToast.AMBER);
				return;
			}
			if (!enabled || generation != uiGeneration || links.kept(name) != link) { links.cancel(name); return; }
			links.checked(link, checked);
			if (checked == null) { unavailableLink(); return; }
			if (checked != link)
			{
				keepLinks(from);
				if (link.ownerKey != null) { refreshAccount(); }
			}
			copyLink(checked.url, title);
		});
	}

	private void copyLink(String url, String title)
	{
		java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(url), null);
		toast.show("Link copied", ClipToast.GREEN);
		clipNotice("Link copied: " + title, " (paste it to share the clip)");
	}

	private double secondsOf(String name)
	{
		for (SavedFile file : savedClips) { if (file.name.equals(name)) { return file.seconds; } }
		return 0;
	}

	/** List earlier clips with saved links. Check a link on demand, never merely for opening RuneLite. */
	private void readLinks(Filepath into)
	{
		Filepath kept = into.joinSegment(ClipLinks.FILE);
		if (!kept.exists()) { return; }
		try (java.io.InputStream in = kept.openInputStream())
		{
			links.read(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), gson);
		}
		catch (java.io.IOException | RuntimeException e)
		{
			log.warn("Could not read the kept clip links", e);
			return;
		}
		List<SavedFile> earlier = new ArrayList<>();
		for (ClipLinks.Kept link : links.saved())
		{
			boolean listed = false;
			for (SavedFile file : savedClips) { if (file.name.equals(link.name)) { listed = true; } }
			if (!listed && into.joinSegment(link.name).exists()) { earlier.add(new SavedFile(link.name, link.seconds, link.title)); }
		}
		savedClips.addAll(0, earlier);
	}

	/** Write the kept links beside the clips: a whole new file, then moved over the old one. */
	private void keepLinks(Filepath into)
	{
		Filepath kept = into.joinSegment(ClipLinks.FILE), draft = into.joinSegment(ClipLinks.FILE + ".draft");
		try
		{
			try (java.io.OutputStream out = draft.openOutputStream())
			{
				out.write(links.toJson(gson).getBytes(java.nio.charset.StandardCharsets.UTF_8));
			}
			draft.moveTo(kept, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		}
		catch (java.io.IOException | RuntimeException e)
		{
			log.warn("Could not keep the clip links", e);
		}
	}

	/** One request for ClipShare, on RuneLite's own HTTP client. A redirect is not followed: it could name another host. */
	private ClipShare.Answer send(String method, String url, Map<String, String> headers, byte[] body) throws java.io.IOException
	{
		okhttp3.Request.Builder request = new okhttp3.Request.Builder().url(url);
		String type = null;
		for (Map.Entry<String, String> header : headers.entrySet())
		{
			if ("content-type".equalsIgnoreCase(header.getKey())) { type = header.getValue(); }
			else { request.header(header.getKey(), header.getValue()); }
		}
		request.method(method, body == null ? null : okhttp3.RequestBody.create(type == null ? null : okhttp3.MediaType.parse(type), body));
		okhttp3.OkHttpClient direct = okHttpClient.newBuilder().cache(null).followRedirects(false).followSslRedirects(false).build();
		try (okhttp3.Response response = direct.newCall(request.build()).execute())
		{
			okhttp3.ResponseBody answer = response.body();
			return new ClipShare.Answer(response.code(), answer == null ? "" : answer.string());
		}
	}

	private void clipNotice(String highlighted, String rest)
	{
		if (config.clipChatMessage()) { say(highlighted, rest); }
	}

	private void say(String highlighted, String rest)
	{
		if (chatMessageManager == null) { return; }
		chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatMessageType.CONSOLE)
			.runeLiteFormattedMessage(new ChatMessageBuilder()
				.append(ChatColorType.HIGHLIGHT).append(highlighted)
				.append(ChatColorType.NORMAL).append(rest)
				.build())
			.build());
	}

	/** The clip key: marks the last moments as a clip in the recording, on the client thread. */
	void clipThat()
	{
		clientThread.invoke(() ->
		{
			OsrsCapture current = capture;
			if (current != null && current.recording() && current.clipMark(config.clipSeconds())) { clippedAt = nanos.getAsLong(); }
			// With Always clip on, the key saves a clip of its own too, recording or not.
			if (loggedIn) { clips.clipKey(); }
		});
	}

	private String lightLabel()
	{
		long at = clippedAt;
		return at >= 0 && nanos.getAsLong() - at < CLIPPED_SHOWN_NANOS ? "CLIPPED" : "REC";
	}

	private boolean lightShown()
	{
		OsrsCapture current = capture;
		return config.recordingLight() && current != null && current.recording();
	}

	/** The player's answer to the panel's question: record at every login, or only after Start. Asked once. */
	void chooseRecordOnLogin(boolean onLogin)
	{
		config.setRecordOnLogin(onLogin);
		config.setLoginChoiceMade(true);
	}

	static String clock(double seconds)
	{
		int s = (int) Math.max(0, seconds);
		return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
			: String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
	}

	/** Whether recording should go on once the game allows it. */
	private boolean resumes()
	{
		return enabled && !stopped && (manual || continuing || config.recordOnLogin());
	}

	private boolean wantsRecording()
	{
		return resumes() && client.getGameState() == GameState.LOGGED_IN && (!config.fightsOnly() || (fight != null && !fightOverLimit));
	}

	/** Each game tick: whether one of the player's listed bosses is near, marking each fight's start and end. */
	private void watchFights()
	{
		String list = config.fightNames();
		if (!list.equals(fightList))
		{
			fightList = list;
			fightNames = fightNames(list);
		}
		long now = nanos.getAsLong();
		String near = null;
		int id = -1;
		WorldView view = client.getTopLevelWorldView();
		if (!fightNames.isEmpty() && view != null && client.getGameState() == GameState.LOGGED_IN)
		{
			for (NPC npc : view.npcs())
			{
				String name = npc == null || npc.getName() == null ? null : Text.removeTags(npc.getName());
				if (name != null && fightNames.contains(name.toLowerCase(Locale.ROOT)))
				{
					near = name;
					id = npc.getId();
					break;
				}
			}
		}
		OsrsCapture current = capture;
		if (near != null)
		{
			if (fight == null)
			{
				fight = near;
				fightNpc = id;
				fightStarted = now;
				if (current != null) { current.fight(near, id, true); }
			}
			fightSeen = now;
			if (now - fightStarted > FIGHT_LIMIT_NANOS) { fightOverLimit = true; }
		}
		else if (fight != null && now - fightSeen > FIGHT_LINGER_NANOS)
		{
			if (current != null) { current.fight(fight, fightNpc, false); }
			fight = null;
			fightNpc = -1;
			fightOverLimit = false;
		}
	}

	/** The boss names a player listed, lower case, separated by commas. */
	static Set<String> fightNames(String list)
	{
		Set<String> names = new HashSet<>();
		for (String name : list.split(","))
		{
			String trimmed = name.trim().toLowerCase(Locale.ROOT);
			if (!trimmed.isEmpty()) { names.add(trimmed); }
		}
		return names;
	}

	/** osrs-date-time-character, and the boss's name for a fight recorded alone. */
	static String fileStem(String playerName, String boss)
	{
		String who = slug(playerName);
		String what = slug(boss);
		String when = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"));
		return "osrs-" + when + (who.isEmpty() ? "" : "-" + who) + (what.isEmpty() ? "" : "-" + what);
	}

	private static String slug(String text)
	{
		return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
	}

	private void changeScene()
	{
		WorldView view = client.getTopLevelWorldView();
		sceneIdentity = SceneIdentity.of(view);
		OsrsCapture current = capture;
		if (current != null) { current.sceneChanged(view); }
		clips.sceneChanged(view);
		rediscover = true;
	}

	private void beginCapture()
	{
		if (!wantsRecording() || capture != null || pendingSave != null || handingOff || folder == null)
		{
			return;
		}
		Player me = client.getLocalPlayer();
		WorldView view = client.getTopLevelWorldView();
		if (view == null || me == null) { return; }
		sceneIdentity = SceneIdentity.of(view);
		String dimension = sceneIdentity.dimension();
		if (series == null)
		{
			series = UUID.randomUUID().toString();
			nextPart = 1;
			earlier = 0;
			pseudonyms.clear();
		}
		// Resolve the filename on the first scene tick, when the character name is available.
		Recorder recorder = new MccrFileRecorder(gson, folder, () ->
		{
			Player who = client.getLocalPlayer();
			return fileStem(who == null ? null : who.getName(), config.fightsOnly() ? fight : null);
		}, executor);
		OsrsCapture next = new OsrsCapture(client, recorder, config, dimension, me.getName(), client.getWorld(),
			series, nextPart++, pseudonyms, config.chunkMinutes() * 60.0);
		next.account(accountKey());
		next.fightOnStart(fight, fightNpc);
		capture = next;
		continuing = true;
		rediscover = true;
		notice = "Recording.";
		next.start().whenComplete((ignored, throwable) ->
		{
			if (throwable != null)
			{
				notice = "Could not start the recording file: " + rootMessage(throwable);
				log.debug("capture open failed", throwable);
			}
		});
	}

	/** Opaque account key; the salt lives in plugin settings. */
	private String accountKey()
	{
		String salt = config.accountSalt();
		if (salt == null || salt.isEmpty())
		{
			salt = AccountKey.newSalt();
			config.setAccountSalt(salt);
		}
		return AccountKey.of(salt, client.getAccountHash());
	}

	private CompletableFuture<Void> endCapture(String reason, boolean openStudio)
	{
		OsrsCapture current = capture;
		capture = null;
		if (current == null)
		{
			return save;
		}
		pendingSave = current;
		handingOff = true;
		CompletableFuture<Void> finishing = current.finish(reason, openStudio, true);
		earlier += current.seconds();
		return watchSave(current, finishing);
	}

	private CompletableFuture<Void> watchSave(OsrsCapture current, CompletableFuture<Void> result)
	{
		// Publication is updated before the returned future completes, including on
		// client shutdown when another client-thread callback cannot be relied on.
		save = result.whenComplete((ignored, throwable) ->
		{
			if (throwable == null)
			{
				if (current.recorder().state() == Recorder.State.COMPLETE)
				{
					saved.add(new SavedFile(fileName(current.recorder(), "recording " + current.part()), current.seconds()));
				}
				pendingSave = null;
				notice = current.recorder().state() == Recorder.State.IDLE
					? "Recording cancelled before the first scene." : "Recording saved.";
			}
			else
			{
				notice = "Recording paused: retry saving or discard the unsaved recording.";
				log.warn("Could not save recording", throwable);
			}
			handingOff = false;
		});
		return save;
	}

	private static String fileName(Recorder recorder, String otherwise)
	{
		Filepath path = recorder instanceof MccrFileRecorder ? ((MccrFileRecorder) recorder).path() : null;
		return path == null ? otherwise : path.getFileName().toString();
	}

	private static String rootMessage(Throwable throwable)
	{
		Throwable cause = throwable;
		while (cause.getCause() != null && cause.getCause() != cause)
		{
			cause = cause.getCause();
		}
		return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
	}

	// The Embertide mark at 16 px: the flame and its play.
	private static BufferedImage icon()
	{
		BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		Path2D.Float flame = new Path2D.Float();
		flame.moveTo(7f, 1f);
		flame.curveTo(11f, 2.1f, 14.8f, 5.1f, 15f, 8.8f);
		flame.curveTo(15.1f, 9.8f, 14.4f, 10.5f, 13.4f, 11.1f);
		flame.lineTo(8.3f, 14.2f);
		flame.curveTo(7.5f, 14.7f, 7.1f, 14.7f, 6.4f, 14.1f);
		flame.curveTo(4.7f, 12.7f, 3.2f, 11.1f, 2f, 9.4f);
		flame.lineTo(4.5f, 10f);
		flame.curveTo(3.5f, 7.9f, 2.3f, 5.8f, 1f, 4.2f);
		flame.curveTo(3.6f, 4.9f, 5.8f, 5.9f, 7.7f, 7.2f);
		flame.curveTo(8.6f, 5.1f, 8.4f, 3.0f, 7f, 1f);
		flame.closePath();
		g.setColor(new Color(0xFF, 0x5A, 0x1F));
		g.fill(flame);
		Path2D.Float play = new Path2D.Float();
		play.moveTo(7f, 7f);
		play.lineTo(12f, 10f);
		play.lineTo(7f, 13f);
		play.closePath();
		g.setColor(new Color(0xFA, 0xF7, 0xF1));
		g.fill(play);
		g.dispose();
		return image;
	}
}
