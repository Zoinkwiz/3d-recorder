package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.inject.Provides;
import gg.embertide.runelite.viewer.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.attribute.FileTime;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.*;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.*;
import net.runelite.client.config.*;
import net.runelite.client.eventbus.*;
import net.runelite.client.events.*;
import net.runelite.client.game.*;
import net.runelite.client.input.KeyManager;
import net.runelite.client.party.*;
import net.runelite.client.plugins.*;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.*;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.*;
import net.runelite.http.api.loottracker.LootRecordType;

// Client callbacks own capture state. Publish a saved file only after the worker seals it.
@Slf4j
@PluginDescriptor(
	name = "3D Replay Recorder",
	internalName = "3d-recorder",
	legacyDataDirectory = "embertide",
	description = "Record and watch 3D replays in RuneLite. Save clips, share links and watch together with your party.",
	tags = {"3d", "replay", "recorder", "recording", "clips", "video", "camera", "embertide", "viewer"}
)
public class EmbertidePlugin extends Plugin {
	@RequiredArgsConstructor
	static final class SavedFile {
		final String name;
		final double seconds;
		final String title;
		final boolean hasMicrophone;
		transient Filepath path;
		transient volatile boolean hidden;
		String subfolder;

		SavedFile at(Filepath file) {
			path = file;
			return this;
		}
		transient volatile ClipWebhooks.Delivery delivery;

		SavedFile(String name, double seconds, String title) { this(name, seconds, title, false); }

		SavedFile(String name, double seconds) { this(name, seconds, null); }
	}

	@RequiredArgsConstructor
	static final class PanelState {
		final String headline, text, current;
		final List<SavedFile> saved;
		final boolean recording, canToggle, askLoginChoice;

		List<SavedFile> clips = List.of();
		boolean hasClearedClips;
		List<ClipLinks.Kept> linksOnly = List.of();
		SavedFile pin;
		boolean canClip;
		Keybind clipHotkey;
		boolean showManualBuffer, manualBuffer, microphoneEnabled, gameEffectsEnabled, audioReady;
		int micTiming;
		int clipBefore, clipAfter, clipHistory, clipTarget, clipAvailable = -1;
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
	private volatile ExecutorService clipAssembler;
	@Inject
	private EmbertideConfig config;
	@Inject
	private Gson gson;
	@Inject
	private ScheduledExecutorService executor;
	private volatile ScheduledExecutorService network;
	@Inject
	private ItemManager itemManager;
	@Inject
	private ChatMessageManager chatMessageManager;
	private final ClipChat clipChat = new ClipChat();
	@Inject
	private KeyManager keyManager;
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private okhttp3.OkHttpClient okHttpClient;
	private volatile ClipShare clipShare;
	private final ClipLinks links = new ClipLinks();
	private String removingLocal;
	private volatile ClipShare.Status accountStatus;
	private volatile long connectingUntil;
	private final ClipToast toast = new ClipToast(() -> this.nanos.getAsLong());
	private final RecordingLight light = new RecordingLight(this::lightShown, this::lightLabel);
	private final Microphone microphone = new Microphone(() -> this.nanos.getAsLong());
	private final MicrophoneChoice microphoneChoice = new MicrophoneChoice();
	private final MicrophoneCheck microphoneCheck = new MicrophoneCheck();
	private Object pendingCheck;
	private volatile ClipWebhooks webhooks;
	Consumer<String> clipboard = url -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
		.setContents(new java.awt.datatransfer.StringSelection(url), null);

	private volatile long clippedAt = -1;
	static final long CLIPPED_SHOWN_NANOS = TimeUnit.SECONDS.toNanos(2);
	private EmbertidePanel panel;
	private NavigationButton navigationButton;
	private final PvpKillCredits pvpKills = new PvpKillCredits();
	private volatile OsrsCapture capture;
	private final ClipBuffers clips = new ClipBuffers(() -> this.nanos.getAsLong(),
		watcher -> new ClipBuffer(watcher, gson, executor), this::clipCapture, this::clipFile, this::clipCompleted,
		() -> gson, task -> executor.execute(task), () -> clipAssembler != null ? clipAssembler : executor);
	static final String READY = "Ready to record.";
	private volatile String notice = READY;
	private boolean rediscover = true;
	private SceneIdentity sceneIdentity;
	private volatile Filepath folder;
	private volatile RecordingFolders recordings;
	private volatile boolean enabled;
	private final PluginClipResults clipResults = new PluginClipResults(task -> clientThread.invokeLater(task),
		() -> enabled && config.clipPlugins() && config.clipPluginResults(), () -> config.clipPluginFiles(),
		() -> !client.isClientThread() && !SwingUtilities.isEventDispatchThread(), () -> this.nanos.getAsLong(),
		message -> eventBus.post(message));
	private volatile boolean loggedIn, preparingFolder, manual, continuing;
	private volatile int uiGeneration;
	private volatile OsrsCapture pendingSave;
	private volatile CompletableFuture<Void> save = CompletableFuture.completedFuture(null);
	private volatile boolean handingOff, stopped;
	static final long KEEP_SERIES_NANOS = TimeUnit.MINUTES.toNanos(5);
	private String series;
	private int nextPart;
	private long heldSince = -1;
	private long heldAccount;
	LongSupplier nanos = System::nanoTime;
	private volatile double earlier;
	private final Map<String, String> pseudonyms = new HashMap<>();
	static final long FIGHT_LINGER_NANOS = TimeUnit.SECONDS.toNanos(30), FIGHT_LIMIT_NANOS = TimeUnit.MINUTES.toNanos(30);
	private volatile String fight;
	private int fightNpc = -1;
	private long fightSeen, fightStarted;
	private boolean fightOverLimit;
	private String fightList;
	private Set<String> fightNames = Set.of();
	private final List<SavedFile> saved = new CopyOnWriteArrayList<>();
	private final List<SavedFile> savedClips = new CopyOnWriteArrayList<>();
	private final RecordingPin pin = new RecordingPin();
	private final HotkeyListener hotkey = new HotkeyListener(() -> config.recordHotkey()) {
		@Override public void hotkeyPressed() { toggleRecording(); }
	};
	private final HotkeyListener clipKey = new HotkeyListener(() -> config.clipHotkey()) {
		@Override public void hotkeyPressed() { clipThat(); }
	};

	private final HotkeyListener shareKey = new HotkeyListener(() -> config.clipShareHotkey()) {
		@Override public void hotkeyPressed() { shareLastClip(); }
	};

	@Provides
	EmbertideConfig provideConfig(ConfigManager configManager) { return configManager.getConfig(EmbertideConfig.class); }

	@Override
	protected void startUp() {
		webhooks = new ClipWebhooks(okHttpClient);
		enabled = true;
		clipAssembler = Executors.newSingleThreadExecutor(task -> {
			var thread = new Thread(task, "Embertide clip assembly");
			thread.setDaemon(true);
			return thread;
		});
		network = Executors.newSingleThreadScheduledExecutor(task -> {
			var thread = new Thread(task, "Embertide uploads");
			thread.setDaemon(true);
			return thread;
		});
		loggedIn = client.getGameState() == GameState.LOGGED_IN;
		viewer.startUp();
		viewer.onPin(name -> pin.matches(recordingFolder(), name),
			(name, title) -> updatePin(name, title, pin.matches(recordingFolder(), name)));
		viewer.onDelete(this::deleteRecording);
		eventBus.register(viewer);
		partyWorker = Executors.newSingleThreadExecutor(task -> {
			var thread = new Thread(task, "Embertide party clips");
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
		SwingUtilities.invokeLater(() -> {
			if (!enabled || generation != uiGeneration) return;
			panel = new EmbertidePanel(this);
			navigationButton = NavigationButton.builder()
				.tooltip("Embertide")
				.icon(icon())
				.priority(7)
				.panel(panel)
				.build();
			clientToolbar.addNavigation(navigationButton);
		});
		if (client.getGameState() == GameState.LOGGED_IN) clientThread.invokeLater(this::beginCapture);
	}

	@Override
	protected void shutDown() {
		enabled = false;
		clipChat.clear();
		stopSharingAndListening();
		continuing = false;
		keyManager.unregisterKeyListener(hotkey);
		keyManager.unregisterKeyListener(clipKey);
		keyManager.unregisterKeyListener(shareKey);
		overlayManager.remove(light);
		overlayManager.remove(toast);
		++uiGeneration;
		EmbertidePanel closingPanel = panel;
		NavigationButton closingButton = navigationButton;
		SwingUtilities.invokeLater(() -> {
			if (closingButton != null) clientToolbar.removeNavigation(closingButton);
			if (closingPanel != null) closingPanel.dispose();
		});
		ExecutorService assembly = clipAssembler;
		clientThread.invoke(() -> {
			clips.stop("plugin stopped").whenComplete((ignored, error) -> { if (assembly != null) assembly.shutdown(); });
			endCapture("plugin stopped", false);
			pvpKills.reset();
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
		if (closing != null) closing.shutdownNow();
	}

	private void onNetwork(Runnable task) {
		ScheduledExecutorService on = network;
		if (on != null) on.execute(task);
	}

	private void onNetworkLater(Runnable task, long seconds) {
		ScheduledExecutorService on = network;
		if (on != null) on.schedule(task, seconds, TimeUnit.SECONDS);
	}

	Viewer viewer() { return viewer; }

	PartyReplay partyReplay() { return partyReplay; }

	void shareParty(PartyReplay.Audience confirmed, String name) {
		PartyReplay replay = partyReplay;
		Filepath from = folder;
		if (replay == null || from == null) return;
		clientThread.invokeLater(() -> {
			SavedFile local = savedFile(name);
			if (replay == partyReplay && local != null && local.path != null) replay.share(confirmed, local.path);
		});
	}

	void partyAction(PartyReplay.View view, Boolean follow) {
		PartyReplay replay = partyReplay;
		if (replay == null) return;
		clientThread.invokeLater(() -> {
			if (replay != partyReplay) return;
			if (follow == null) replay.stop(view);
			else replay.watch(view, follow);
		});
	}

	@Subscribe
	public void onEmbertideReplayMessage(EmbertideReplayMessage message) {
		PartyReplay replay = partyReplay;
		if (replay == null) return;
		clientThread.invokeLater(() -> { if (replay == partyReplay) replay.receive(message); });
	}

	@Subscribe
	public void onPluginMessage(PluginMessage message) {
		if (!"3d-recorder".equals(message.getNamespace()) || !"clip".equals(message.getName())) return;
		PluginClipRequests requests = clips.pluginRequests();
		if (requests == null || !enabled || !loggedIn || !config.clipPlugins()) return;
		long now = nanos.getAsLong();
		var trigger = requests.accept(message.getData(), now);
		if (trigger == null) return;
		clipResults.listen(trigger, message.getData().get("requestId"), Boolean.TRUE.equals(message.getData().get("includeFile")));
		clientThread.invoke(() -> {
			if (requests == clips.pluginRequests() && enabled && loggedIn && config.clipPlugins() && clips.running()) {
				clips.queue(trigger, now);
			} else { clipResults.saveFailed(trigger); }
		});
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event) {
		loggedIn = event.getGameState() == GameState.LOGGED_IN;
		if (!loggedIn) {
			pvpKills.reset();
			stopMicrophone();
		}
		if (loggedIn && clips.hopping() && clips.resumeHop(accountKey())) changeScene();
		forAllCaptures(c -> c.gameState(event.getGameState().name()));
		switch (event.getGameState()) {
			case LOADING:
				forAllCaptures(c -> c.loading(true));
				clips.rediscover();
				rediscover = true;
				break;
			case LOGGED_IN:
				forAllCaptures(c -> c.loading(false));
				clips.rediscover();
				rediscover = true;
				if (heldSince >= 0) {
					long account = client.getAccountHash();
					if (account == -1 || account != heldAccount || nanos.getAsLong() - heldSince > KEEP_SERIES_NANOS) series = null;
					heldSince = -1;
				}
				if (capture == null) {
					beginCapture();
				} else if (!SceneIdentity.of(client.getTopLevelWorldView()).equals(sceneIdentity)) {
					changeScene();
				}
				break;
			case LOGIN_SCREEN:
				clips.stop("logged out");
				continuing = false;
				endCapture("logged out", config.openStudioOnLogout());

				if (heldSince < 0) series = null;
				break;
			case HOPPING:
			case CONNECTION_LOST:

				if (event.getGameState() == GameState.HOPPING) { clips.beginHop(config.clipAfter()); }
				else { clips.stop("logged out"); }
				endCapture("logged out", false);
				if (series != null && heldSince < 0) {
					heldSince = nanos.getAsLong();
					heldAccount = client.getAccountHash();
				}
				break;
			default:
				break;
		}
	}

	@Subscribe
	public void onGameTick(GameTick event) {
		loggedIn = client.getGameState() == GameState.LOGGED_IN;
		drainMicrophone();
		watchFights();
		tickClips();
		OsrsCapture current = capture;
		if (current != null && config.fightsOnly() && (fight == null || fightOverLimit)) {
			endCapture(fight == null ? "fight over" : "fight limit", false);
			series = null;
			return;
		}
		if (current == null) {
			if (wantsRecording()) beginCapture();
			current = capture;
			if (current == null) return;
		}
		if (!SceneIdentity.of(client.getTopLevelWorldView()).equals(sceneIdentity)) {
			changeScene();
			current = capture;
			if (current == null) return;
		}
		if (current.exhausted()) {
			endCapture(current.reason(), false);
			beginCapture();
			current = capture;
			if (current == null) return;
		}
		if (!current.recording()) return;
		boolean opening = rediscover;
		if (current.tick(rediscover)) rediscover = false;
		if (opening) current.clientTick();
	}

	@Subscribe
	public void onClientTick(ClientTick event) {
		PartyReplay replay = partyReplay;
		if (replay != null) replay.tick();
		OsrsCapture current = capture;
		if (!microphoneCheck.active()) {
			microphone.enable(enabled && loggedIn && !microphoneChoice.blocked()
				&& ((current != null && current.opened()) || clips.ready()) && config.recordMicrophone());
			drainMicrophone();
		}
		if (current != null && current.recording() && !rediscover && client.getGameState() == GameState.LOGGED_IN) {
			current.clientTick();
		}
		if (client.getGameState() == GameState.LOGGED_IN) clips.clientTick();
	}

	private void drainMicrophone() {
		if (microphoneCheck.active()) return;
		for (Microphone.Block block = microphone.poll(); block != null; block = microphone.poll()) {
			var samples = block;
			forAllCaptures(c -> c.microphone(samples));
		}
	}

	private void tickClips() {
		var wanted = new ClipTriggers.Wanted(config);
		boolean available = enabled && folder != null && wanted.any();
		if (available && clips.hopping()) return;
		boolean can = available && loggedIn;
		if (can && wanted.pvpKills) {
			pvpKills.tick(client, at -> clips.queue(new ClipTriggers.Trigger(ClipTriggers.PVP_KILL, "PvP kill"), at));
		} else { pvpKills.reset(); }
		if (can && clips.running() && !SceneIdentity.of(client.getTopLevelWorldView()).equals(sceneIdentity)) changeScene();
		clips.tick(can, wanted, config.clipBefore(), config.clipAfter());
	}

	private OsrsCapture clipCapture(Recorder buffer, Map<String, String> names) {
		var me = client.getLocalPlayer();
		var view = client.getTopLevelWorldView();
		if (me == null || view == null) return null;
		if (sceneIdentity == null) sceneIdentity = SceneIdentity.of(view);
		OsrsCapture next = new OsrsCapture(client, buffer, config, SceneIdentity.of(view).dimension(), me.getName(), client.getWorld(),
			UUID.randomUUID().toString(), 1, names, ClipBuffers.MAX_CLIP_S);
		next.session().clock(nanos, Instant::now);
		next.account(accountKey());
		next.start();
		return next;
	}

	private Recorder clipFile(String fileTag) {
		Filepath into = recordingFolder();
		if (into == null) return null;

		var who = client.getLocalPlayer();
		String stem = fileStem(who == null ? null : who.getName(), "clip-" + fileTag);
		return new MccrFileRecorder(gson, into, () -> stem, executor);
	}

	private void forAllCaptures(Consumer<OsrsCapture> event) {
		OsrsCapture current = capture;
		if (current != null) event.accept(current);
		clips.all(event);
	}

	private void forSceneCaptures(Consumer<OsrsCapture> event) {
		OsrsCapture current = capture;
		if (current != null && !rediscover) event.accept(current);
		clips.each(event);
	}

	@Subscribe public void onNpcSpawned(NpcSpawned event) { forAllCaptures(c -> c.actorSpawned(event.getNpc())); }

	@Subscribe
	public void onNpcDespawned(NpcDespawned event) { forAllCaptures(c -> c.actorDespawned(event.getNpc())); }

	@Subscribe
	public void onPlayerSpawned(PlayerSpawned event) { forAllCaptures(c -> c.actorSpawned(event.getPlayer())); }

	@Subscribe
	public void onPlayerDespawned(PlayerDespawned event) { forAllCaptures(c -> c.actorDespawned(event.getPlayer())); }

	@Subscribe
	public void onOverheadTextChanged(OverheadTextChanged event) {
		var actor = event.getActor();
		if (!config.recordOverheadText() || !(actor instanceof NPC) || !config.trackNpcs()) return;
		forSceneCaptures(c -> c.overhead(actor, event.getOverheadText(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event) {
		forSceneCaptures(c -> c.hitsplat(event.getActor(), event.getHitsplat(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onProjectileMoved(ProjectileMoved event) {
		forSceneCaptures(c -> c.projectile(event.getProjectile(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onSoundEffectPlayed(SoundEffectPlayed event) {
		if (!config.recordGameSounds() || (viewer != null && viewer.playingEffect())) return;
		forSceneCaptures(c -> c.sound(event.getSoundId(), event.getDelay(), event.getSource(), null, null, null, client.getLocalPlayer()));
	}

	@Subscribe
	public void onAreaSoundEffectPlayed(AreaSoundEffectPlayed event) {
		if (!config.recordGameSounds() || (viewer != null && viewer.playingEffect())) return;
		forSceneCaptures(c -> c.sound(event.getSoundId(), event.getDelay(), event.getSource(), event.getSceneX(), event.getSceneY(), event.getRange(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onActorDeath(ActorDeath event) {
		if (clips.running() && enabled && loggedIn && config.clipPvpKills()) {
			pvpKills.died(event.getActor(), client.getLocalPlayer(), nanos.getAsLong());
		}
		forSceneCaptures(c -> c.actorDied(event.getActor(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onPostMenuSort(PostMenuSort event) {
		if (!enabled || !config.clipChatMessage()) return;
		clipChat.menu(client, (file, title) -> { if (enabled && config.clipChatMessage()) viewer.load(file, title); });
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event) {
		forSceneCaptures(c -> c.click(event.getMenuEntry(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onStatChanged(StatChanged event) {
		forAllCaptures(c -> c.statChanged(event.getSkill(), event.getLevel(), event.getXp(), event.getBoostedLevel()));
	}

	@Subscribe
	public void onChatMessage(ChatMessage event) {
		var me = client.getLocalPlayer();
		if (me == null) return;
		forAllCaptures(c -> chatMessage(c, event, me));
	}

	private void chatMessage(OsrsCapture current, ChatMessage event, Player me) {
		var sender = event.getName() == null ? "" : Text.removeTags(event.getName());
		current.chatbox(event.getType(), sender, event.getMessage(), me.getName() != null && sender.equalsIgnoreCase(Text.removeTags(me.getName())));
		if (event.getType() == ChatMessageType.GAMEMESSAGE || event.getType() == ChatMessageType.SPAM) {
			if (config.recordMoments()) current.gameMessage(GameMessages.match(event.getType(), event.getMessage()));
			return;
		}
		if (!config.recordOwnChat() || event.getType() != ChatMessageType.PUBLICCHAT) return;
		if (!Text.removeTags(event.getName()).equalsIgnoreCase(Text.removeTags(me.getName()))) return;
		current.ownChat(Text.removeTags(event.getMessage()), me.getName());
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event) {
		if ((capture == null && !clips.running()) || !config.recordMoments()) return;
		var npc = event.getNpc();
		var items = priced(event.getItems());
		forAllCaptures(c -> c.loot("npc", npc == null ? null : npc.getName(), npc, items));
	}

	@Subscribe
	public void onLootReceived(LootReceived event) {
		if ((capture == null && !clips.running()) || !config.recordMoments() || event.getType() == null
			|| event.getType() == LootRecordType.NPC) {
			return;
		}
		var kind = event.getType().name().toLowerCase(Locale.ROOT);
		String name = "player".equals(kind) ? null : event.getName();
		var items = priced(event.getItems());
		forAllCaptures(c -> c.loot(kind, name, null, items));
	}

	private List<int[]> priced(Collection<ItemStack> items) {
		List<int[]> out = new ArrayList<>();
		if (items == null) return out;
		for (var stack : items) {
			long each = itemManager.getItemPrice(itemManager.canonicalize(stack.getId()));
			out.add(new int[]{stack.getId(), stack.getQuantity(), (int) Math.min(each, Integer.MAX_VALUE)});
		}
		return out;
	}

	@Subscribe
	public void onGameObjectSpawned(GameObjectSpawned event) {
		objectChanged(event.getTile(), event.getGameObject(), true);
	}

	@Subscribe
	public void onGameObjectDespawned(GameObjectDespawned event) {
		objectChanged(event.getTile(), event.getGameObject(), false);
	}

	@Subscribe
	public void onWallObjectSpawned(WallObjectSpawned event) {
		objectChanged(event.getTile(), event.getWallObject(), true);
	}

	@Subscribe
	public void onWallObjectDespawned(WallObjectDespawned event) {
		objectChanged(event.getTile(), event.getWallObject(), false);
	}

	@Subscribe
	public void onGroundObjectSpawned(GroundObjectSpawned event) {
		objectChanged(event.getTile(), event.getGroundObject(), true);
	}

	@Subscribe
	public void onGroundObjectDespawned(GroundObjectDespawned event) {
		objectChanged(event.getTile(), event.getGroundObject(), false);
	}

	@Subscribe
	public void onDecorativeObjectSpawned(DecorativeObjectSpawned event) {
		objectChanged(event.getTile(), event.getDecorativeObject(), true);
	}

	@Subscribe
	public void onDecorativeObjectDespawned(DecorativeObjectDespawned event) {
		objectChanged(event.getTile(), event.getDecorativeObject(), false);
	}

	@Subscribe
	public void onItemSpawned(ItemSpawned event) {
		if (client.getGameState() != GameState.LOGGED_IN) return;
		forSceneCaptures(c -> c.itemChanged(event.getTile(), event.getItem(), true));
	}

	@Subscribe
	public void onItemDespawned(ItemDespawned event) {
		if (client.getGameState() != GameState.LOGGED_IN) return;
		forSceneCaptures(c -> c.itemChanged(event.getTile(), event.getItem(), false));
	}

	private void objectChanged(Tile tile, TileObject object, boolean spawned) {
		if (client.getGameState() != GameState.LOGGED_IN) return;
		forSceneCaptures(c -> c.objectChanged(tile, object, spawned));
	}

	@Subscribe
	public void onClientShutdown(ClientShutdown event) {
		enabled = false;
		pvpKills.reset();
		stopSharingAndListening();
		event.waitFor(clips.stop("client closed"));
		event.waitFor(endCapture("client closed", false));
	}

	private void stopSharingAndListening() {
		stopMicrophone();
		clipResults.clear();
		ClipWebhooks routes = webhooks;
		webhooks = null;
		if (routes != null) routes.clear();
	}

	ClipWebhooks webhooks() { return webhooks; }

	private synchronized void prepareFolder() {
		if (preparingFolder || folder != null) return;
		preparingFolder = true;
		notice = "Preparing the recording folder…";
		executor.execute(() -> {
			try {
				Filepath into = getPluginDirectory();
				var locations = new RecordingFolders(into);
				try { locations.restore(); } catch (IOException | RuntimeException e) {
					toast.show("Saved folder unavailable. Using the default.", ClipToast.AMBER);
				}
				microphoneChoice.read(into, microphone);
				try { pin.read(into, gson); }
				catch (IOException | RuntimeException e) { log.warn("Could not read the pinned recording", e); }
				recordings = locations;
				viewer.folder(locations.current());
				folder = into;
				readLinks(folder);
				refreshAccount();
				notice = READY;
			} catch (IOException | RuntimeException e) {
				notice = "Could not prepare the recording folder: " + rootMessage(e)
					+ "\nPress Start recording to retry.";
			} finally { preparingFolder = false; }
		});
	}

	String folderPath() {
		Filepath where = recordingFolder();
		return where == null ? "The recording folder is not ready yet." : where.toString();
	}

	Filepath recordingFolder() {
		RecordingFolders locations = recordings;
		return locations == null ? folder : locations.current();
	}

	Filepath defaultFolder() { return folder; }

	void chooseFolder(Filepath selected) {
		RecordingFolders locations = recordings;
		if (!enabled || locations == null || selected == null) return;
		executor.execute(() -> {
			try {
				locations.select(selected);
				viewer.folder(locations.current());
				toast.show(selected.startsWith(folder) ? "Recording folder saved" : "Recording folder set for this session", ClipToast.GREEN);
			} catch (IOException | RuntimeException unavailable) {
				toast.show("Cannot write there. Folder unchanged.", RecordingLight.RED);
			}
		});
	}

	boolean canRecover() { return saveFailed(pendingSave); }

	private static boolean saveFailed(OsrsCapture pending) {
		return pending != null && pending.recorder().state() == Recorder.State.FAILED;
	}

	void retrySave() {
		clientThread.invoke(() -> {
			if (canRecover()) {
				handingOff = true;
				watchSave(pendingSave, pendingSave.recorder().finish());
			}
		});
	}

	void discardSave() {
		clientThread.invoke(() -> {
			if (canRecover()) {
				((MccrFileRecorder) pendingSave.recorder()).discard();
				pendingSave = null;
				save = CompletableFuture.completedFuture(null);
				notice = "Unsaved recording discarded.";
			}
		});
	}

	void toggleRecording() {
		PanelState state = panelState();
		if (!state.canToggle) return;
		if (state.recording) {
			stopRecording();
		} else {
			startRecording();
		}
	}

	void startRecording() {
		stopped = false;
		manual = true;
		if (folder == null) prepareFolder();
		clientThread.invoke(() -> { if (capture == null && client.getGameState() == GameState.LOGGED_IN) beginCapture(); });
	}

	void stopRecording() {
		stopped = true;
		manual = false;
		continuing = false;
		clientThread.invoke(() -> endCapture("stopped by you", false));
	}

	PanelState panelState() {
		OsrsCapture current = capture;
		List<SavedFile> files = new ArrayList<>(saved);
		var text = new StringBuilder();
		if (microphoneCheck.active()) {
			text.append("Mic test in progress. Your test stays out of clips and recordings.\n\n");
		} else if (microphone.status() == Microphone.Status.RETRYING) {
			text.append("Mic disconnected. Retrying automatically.\n\n");
		} else if (microphone.failed()) {
			text.append("Microphone unavailable. Check input permissions and toggle Record microphone to retry.\n\n");
		} else if (microphone.listening()) {
			text.append(current == null ? "Microphone on for clips.\n\n" : "Microphone on.\n\n");
		}
		if (current == null) {
			OsrsCapture pending = pendingSave;
			boolean recover = saveFailed(pending);
			boolean resume = resumes();
			text.append(handingOff ? "Saving your recording." + (resume ? " Recording resumes after it is saved." : "")
				: recover ? "Recording paused. The unsaved part is kept as a .partial file.\n\n"
					+ pending.recorder().error() + "\n\nRetry saving, or discard it."

				: stopped || (!loggedIn && READY.equals(notice)) ? "" : notice);
			boolean in = loggedIn;
			if (in && !stopped && !recover && !handingOff && config.fightsOnly() && fight == null) {
				text.append("\n\nRecording starts when one of your bosses is near.");
			}
			if (!in) {
				text.append(resume ? "\n\nLog in to the game to start recording." : "\n\nAfter you log in to the game, press Start recording.");
			}
			return withClips(new PanelState(handingOff ? "Saving…" : "Not recording", text.toString().trim(), "", files, handingOff && resume,
				in && !recover && (pending == null || handingOff), !config.loginChoiceMade()));
		}

		String line = current.status();
		if (!line.startsWith("Recording")) text.append(line).append("\n\n");
		Recorder recorder = current.recorder();
		if (recorder.state() == Recorder.State.FAILED) text.append("Cannot save: ").append(recorder.error());
		boolean recording = current.recording();
		String headline = recording ? "Recording · " + clock(earlier + current.seconds()) : "Not recording";
		return withClips(new PanelState(headline, text.toString().trim(), fileName(recorder, ""), files, recording, recording, !config.loginChoiceMade()));
	}

	private PanelState withClips(PanelState state) {
		state.clips = new ArrayList<>(savedClips);
		var shared = links.saved();
		if (!shared.isEmpty()) {
			Set<String> local = new HashSet<>();
			for (var clip : state.clips) local.add(clip.name);
			shared.removeIf(link -> local.contains(link.name));
			state.linksOnly = shared;
		}
		state.pin = pin.promote(state.clips);

		state.hasClearedClips = state.clips.removeIf(clip -> clip.hidden && !RecordingPin.matches(state.pin, clip));
		var wanted = new ClipTriggers.Wanted(config);
		state.canClip = enabled && loggedIn && wanted.any() && clips.ready();
		state.clipHotkey = config.clipHotkey();
		state.showManualBuffer = !wanted.hasTriggers();
		state.manualBuffer = wanted.manual;
		state.microphoneEnabled = config.recordMicrophone();
		state.gameEffectsEnabled = config.recordGameSounds();
		state.micTiming = config.micTiming();
		state.audioReady = enabled && folder != null;
		state.clipBefore = config.clipBefore();
		state.clipHistory = clips.historySeconds();
		state.clipAfter = config.clipAfter();
		state.clipTarget = wanted.beforeSeconds(state.clipBefore);
		state.clipAvailable = clips.bufferedSeconds();
		var account = accountStatus;
		state.connected = account != null && account.connected;
		state.connecting = connectingUntil > System.currentTimeMillis();
		state.usedBytes = account == null ? 0 : account.usedBytes;
		state.quotaBytes = account == null ? 0 : account.quotaBytes;
		return state;
	}

	void clearRecentClips(Collection<SavedFile> targets) { setClipsHidden(targets, true); }

	void restoreRecentClips() { setClipsHidden(savedClips, false); }

	private void setClipsHidden(Collection<SavedFile> targets, boolean hidden) {
		boolean persist = false;
		synchronized (links) {
			for (var clip : targets) {
				if (clip.hidden == hidden || clip.title == null) continue;
				if (hidden && (pin.matches(clip) || linkState(clip.name).pending())) continue;
				clip.hidden = hidden;
				var kept = links.kept(clip.name);
				if (kept != null) {
					kept.hidden = hidden;
					persist = true;
				}
			}
		}
		Filepath into = folder;
		if (persist && into != null) onNetwork(() -> keepLinks(into));
	}

	void togglePin(String name, String title) { updatePin(name, title, pin.matches(name)); }

	private void updatePin(String name, String title, boolean remove) {
		Filepath into = folder;
		if (!enabled || into == null) return;
		Filepath where = recordingFolder();
		executor.execute(() -> {
			try {
				SavedFile next = remove ? null : pinnedFile(where, name, title).at(where.joinSegment(name));
				if (next != null) next.subfolder = RecordingFolders.relative(into, where);
				pin.save(into, gson, next);
				toast.show(next == null ? "Recording unpinned" : RecordingFolders.EXTERNAL.equals(next.subfolder)
					? "Pinned for this session" : "Pinned to Recent clips", ClipToast.GREEN);
			} catch (IOException | RuntimeException e) {
				log.warn("Could not update the pinned recording", e);
				toast.show("Could not update Recent clips", RecordingLight.RED);
			}
		});
	}

	void deleteRecording(Filepath path, long bytes, FileTime modified) throws IOException {
		Filepath where = recordingFolder();
		var name = path.getFileName();
		if (!enabled || where == null || !(name.endsWith(MccrFileRecorder.EXTENSION) || name.endsWith(".mccr")
			|| name.endsWith(".embertide")) || name.contains("/") || name.contains("\\")
			|| !path.equals(where.joinSegment(name)) || !path.isFile() || bytes < 0 || path.size() != bytes
			|| modified == null || !modified.equals(path.getLastModifiedTime())) {
			throw new IOException("File changed or unavailable. Reopen the list.");
		}
		ClipLinks.State state;
		synchronized (links) {
			state = linkState(name);
			if (state.pending()) throw new IOException("Finish the upload or cancel it first.");
			removingLocal = name;
		}
		try {
			path.delete();
			clipChat.forget(path);
			pin.deleted(path);
			saved.removeIf(file -> path.equals(file.path));
			if (savedClips.removeIf(file -> path.equals(file.path))) {
				if (state.kind == ClipLinks.Kind.FAILED) links.cancel(name);
				clipResults.uploadStopped(name, true);
			}
		} finally { synchronized (links) { removingLocal = null; } }
	}

	private SavedFile pinnedFile(Filepath into, String name, String title) {
		SavedFile known = savedFile(name);
		if (known != null && known.path != null && !known.path.equals(into.joinSegment(name))) known = null;
		if (known != null) return new SavedFile(name, known.seconds, title, known.hasMicrophone);
		if (name.endsWith(MccrFileRecorder.EXTENSION)) {
			try (InputStream in = into.joinSegment(name).openInputStream()) {
				return new SavedFile(name, 0, title, ClipShare.contents(in, gson).microphone);
			}
		catch (IOException | RuntimeException unreadable) { /* The viewer reports unreadable files when opened. */ }
		}
		return new SavedFile(name, 0, title);
	}

	// A failed save must never publish a local reference or a watch link.
	private void clipCompleted(ClipTriggers.Trigger trigger, Recorder file, ClipBuffers.Saved finished) {
		if (file == null) {
			clipResults.saveFailed(trigger);
			if (enabled) toast.show("Could not save clip. Check available history and disk space.", ClipToast.AMBER);
			return;
		}

		String title = trigger.title;
		if ("clip_key".equals(trigger.reason)) { title = "Clip · " + java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")); }
		String name = fileName(file, title);
		var savedClip = new SavedFile(name, finished.seconds, title, finished.microphone);
		if (file instanceof MccrFileRecorder) savedClip.at(((MccrFileRecorder) file).path());
		ClipWebhooks routes = webhooks;
		if (routes != null) savedClip.delivery = routes.plan(trigger.reason);
		savedClips.add(savedClip);
		Filepath path = file.state() == Recorder.State.COMPLETE ? savedClip.path : null;
		clipResults.saved(trigger, name, finished.id, path);
		if (enabled && path != null && config.clipChatMessage() && chatMessageManager != null) {
			chatMessageManager.queue(clipChat.saved(path, title));
		}
		if (config.clipShareEvery()) shareClip(name, title, true);
	}

	void shareClip(String name, String title) { shareClip(name, title, false, true); }

	void shareLastClip() {
		List<SavedFile> clips = new ArrayList<>(savedClips);
		if (clips.isEmpty()) {
			toast.show("No clip to share yet", ClipToast.AMBER);
			return;
		}
		var last = clips.get(clips.size() - 1);
		shareClip(last.name, last.title, false);
	}

	void shareClip(String name, String title, boolean auto) { shareClip(name, title, auto, false); }

	private void shareClip(String name, String title, boolean auto, boolean replace) {
		Filepath from = folder;
		if (!enabled || from == null || name == null) return;
		ClipLinks.State existing;
		SavedFile selected;
		synchronized (links) {
			selected = savedFile(name);
			if (selected == null || selected.path == null || name.equals(removingLocal)) return;
			existing = links.existingOrBegin(name, System.currentTimeMillis(), replace);

			if (existing == null) selected.hidden = false;
		}
		if (existing != null) {
			if (existing.kind == ClipLinks.Kind.READY || existing.kind == ClipLinks.Kind.EXPIRED) { copyExistingLink(name, title); }
			else if (existing.kind == ClipLinks.Kind.UNAVAILABLE) { unavailableLink(name); }
			return;
		}
		int generation = uiGeneration;
		executor.execute(() -> {
			try (InputStream in = selected.path.openInputStream()) {
				var parts = ClipShare.contents(in, gson);
				if (!enabled || generation != uiGeneration) { links.cancel(name); return; }
				boolean confirm = !config.clipShareAgreed() || config.clipShareAlwaysAsk();
				boolean askScreen = parts.screen && (!auto || confirm) && config.clipShareAsk();
				boolean includeScreen = parts.screen && config.clipShareScreen();
				if (confirm || askScreen || (!auto && parts.microphone)) {
					askUpload(name, askScreen ? ClipLinks.Screen.ASK :
						(includeScreen ? ClipLinks.Screen.INCLUDE : ClipLinks.Screen.OMIT), parts.microphone);
					return;
				}

				// An unattended upload never includes the mic.
				queueUpload(from, name, title, new ClipShare.Parts(includeScreen, false), parts.microphone);
			} catch (IOException | RuntimeException e) {
				failedLink(name, title, e);
			}
		});
	}

	private void askUpload(String name, ClipLinks.Screen screen, boolean hasMicrophone) {
		links.asking(name, screen, hasMicrophone);
		toast.show("Confirm the upload in the Embertide panel", ClipToast.AMBER);
		SwingUtilities.invokeLater(() -> {
			if (enabled && navigationButton != null && linkState(name).kind == ClipLinks.Kind.ASKING) {
				clientToolbar.openPanel(navigationButton);
				panel.showUploads();
			}
		});
	}

	void answerLink(String name, String title, Boolean screen, boolean remember, boolean includeMicrophone) {
		Filepath from = folder;
		var prompt = linkState(name);
		if (prompt.kind != ClipLinks.Kind.ASKING) return;
		if (screen == null || from == null) {
			links.cancel(name);
			clipResults.uploadStopped(name, true);
			toast.show("Upload cancelled", ClipToast.AMBER);
			return;
		}
		if (remember && prompt.screen == ClipLinks.Screen.ASK) {
			config.setClipShareScreen(screen);
			config.setClipShareAsk(false);
		}
		agreeToUploads();
		queueUpload(from, name, title, new ClipShare.Parts(screen, includeMicrophone && prompt.hasMicrophone), prompt.hasMicrophone);
	}

	private void queueUpload(Filepath from, String name, String title, ClipShare.Parts include, boolean hasMicrophone) {
		links.uploading(name, 0);
		toast.hold("Uploading clip…", ClipToast.AMBER);
		onNetwork(() -> {
			try { uploadClip(from, name, title, readClip(name), include, hasMicrophone); }
			catch (IOException | RuntimeException e) { failedLink(name, title, e); }
		});
	}

	boolean uploadAgreed() { return config.clipShareAgreed(); }

	void agreeToUploads() { config.setClipShareAgreed(true); }

	@Subscribe
	public void onConfigChanged(ConfigChanged event) {
		if (!EmbertideConfig.GROUP.equals(event.getGroup())) return;
		if ("recordMicrophone".equals(event.getKey())) stopMicrophone();
		if ("clipPlugins".equals(event.getKey()) || "clipPluginResults".equals(event.getKey())) clipResults.clear();
		if ("clipPluginFiles".equals(event.getKey())) clipResults.revokeFiles();
		if ("clipPvpKills".equals(event.getKey())) clientThread.invoke(pvpKills::reset);
		if ("clipManual".equals(event.getKey()) && !"true".equals(event.getNewValue())) {
			clientThread.invoke(() -> {
				if (new ClipTriggers.Wanted(config).any()) return;
				clips.stop("clips off");
				if (capture == null && !microphoneCheck.active()) microphone.enable(false);
			});
		}
		if ("clipShareEvery".equals(event.getKey()) && "true".equals(event.getNewValue())) agreeToUploads();
	}

	private byte[] readClip(String name) throws IOException {
		SavedFile current = savedFile(name);
		if (current == null || current.path == null) throw new IOException("This clip is unavailable.");
		try (InputStream in = current.path.openInputStream()) {
			return in.readAllBytes();
		}
	}

	private void uploadClip(Filepath from, String name, String title, byte[] file, ClipShare.Parts include,
		boolean hasMicrophone) throws java.io.IOException {
		ClipShare share = share(from);
		SavedFile local = savedFile(name);
		double seconds = local == null ? 0 : local.seconds;
		byte[] thumbnail = config.clipThumbnail() ? ClipThumbnail.render(client, clientThread, file) : null;
		var link = share.upload(file, title, name, seconds, include, thumbnail,
			percent -> {
				links.uploading(name, percent);
				toast.hold("Uploading clip… " + percent + "%", ClipToast.AMBER);
			});
		var kept = new ClipLinks.Kept(name, title, seconds, link.url, link.expiresAt, link.recordingId, link.ownerKey,
			hasMicrophone, include.microphone);
		if (local != null && local.path != null) kept.subfolder = RecordingFolders.relative(from, local.path.getParent());
		links.ready(kept);
		clipResults.uploaded(name, link);
		keepLinks(from);
		copyLink(link.url, title);
		notifyWebhooks(name, link.url);
		if (share.connected()) { refreshAccount(); } else { accountStatus = null; }
	}

	private void notifyWebhooks(String name, String url) {
		ClipWebhooks routes = webhooks;
		if (!enabled || routes == null) return;
		for (var clip : savedClips) {
			if (!clip.name.equals(name)) continue;
			var delivery = clip.delivery;
			clip.delivery = null;
			routes.send(delivery, url, ok -> {
				if (!ok && routes == webhooks) toast.show("Clip uploaded. Webhook failed.", ClipToast.AMBER);
			});
			return;
		}
	}

	private synchronized ClipShare share(Filepath from) {
		ClipShare share = clipShare;
		if (share == null) {
			var kept = from.joinSegment(DEVICE_FILE);
			var devices = new ClipShare.Devices() {
				@Override
				public String load() {
					if (!kept.exists()) return null;
					try (java.io.InputStream in = kept.openInputStream()) {
						String token = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
						return token.isEmpty() ? null : token;
					} catch (java.io.IOException e) { return null; }
				}

				@Override
				public void save(String token) {
					try {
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

	static final String DEVICE_FILE = "embertide-device.key";

	void refreshAccount() {
		Filepath from = folder;
		if (from == null || !from.joinSegment(DEVICE_FILE).exists()) return;
		onNetwork(() -> {
			try {
				var status = share(from).status();
				accountStatus = status;
				if (status.connected && connectingUntil > 0) {
					connectingUntil = 0;
					toast.show("Connected to Embertide", ClipToast.GREEN);
				}
			}
		catch (java.io.IOException | RuntimeException e) { log.debug("Could not read this game's Embertide account", e); }
		});
	}

	void connectAccount() {
		Filepath from = folder;
		if (from == null) return;
		onNetwork(() -> {
			try {
				String code = share(from).connectCode();
				LinkBrowser.browse(ClipShare.SITE + "/connect#code=" + code);
				connectingUntil = System.currentTimeMillis() + 10*60_000L;
				toast.show("Confirm in your browser to connect", ClipToast.AMBER);
				pollAccount(from);
			} catch (java.io.IOException | RuntimeException e) {
				var why = e.getMessage() == null ? "something went wrong." : e.getMessage();
				toast.show("Could not connect: " + why, RecordingLight.RED);
				say("Could not connect to Embertide: ", why);
			}
		});
	}

	private void pollAccount(Filepath from) {
		if (connectingUntil <= System.currentTimeMillis()) return;
		onNetworkLater(() -> {
			try {
				var status = share(from).status();
				accountStatus = status;
				if (status.connected) {
					connectingUntil = 0;
					toast.show("Connected to Embertide", ClipToast.GREEN);
					return;
				}
			}
		catch (java.io.IOException | RuntimeException e) { log.debug("Could not read this game's Embertide account", e); }
			pollAccount(from);
		}, 5);
	}

	void disconnectAccount() {
		ClipShare share = clipShare;
		if (share != null) { share.disconnect(); } else {
			Filepath from = folder;
			if (from != null) share(from).disconnect();
		}
		accountStatus = null;
		connectingUntil = 0;
		toast.show("Disconnected. Remove it from Connected games on embertide.gg too.", ClipToast.AMBER);
	}

	ClipLinks.Kept keptLink(String name) { return links.kept(name); }

	void saveToAccount(String name) {
		var link = links.kept(name);
		if (link != null && link.ownerKey != null) LinkBrowser.browse(link.ownLink());
	}

	void deleteLink(String name, String title) {
		Filepath from = folder;
		var link = links.kept(name);
		if (from == null || link == null || link.ownerKey == null || link.recordingId == null) return;
		onNetwork(() -> {
			try {
				var saved = share(from).removeGuestLink(link);
				if (saved != null) {
					links.checked(link, saved);
					keepLinks(from);
					toast.show("This link is still on. Turn it off in your account.", ClipToast.AMBER);
					return;
				}
				links.forget(name);
				keepLinks(from);
				toast.show("Link deleted", ClipToast.GREEN);
			} catch (java.io.IOException | RuntimeException e) {
				var why = e.getMessage() == null ? "something went wrong." : e.getMessage();
				toast.show("Could not delete: " + why, RecordingLight.RED);
				say("Could not delete the link to " + title + ": ", why);
			}
		});
	}

	private void failedLink(String name, String title, Exception e) {
		log.warn("Could not upload a clip", e);
		var why = e.getMessage() == null ? "something went wrong." : e.getMessage();
		links.failed(name, why);
		clipResults.uploadStopped(name, false);
		toast.show("Upload failed: " + why, RecordingLight.RED);
		say("Could not upload " + title + ": ", why);
	}

	ClipLinks.State linkState(String name) { return links.state(name, System.currentTimeMillis()); }

	void openLink(String name) {
		var state = linkState(name);
		if (state.kind == ClipLinks.Kind.READY) LinkBrowser.browse(state.url);
	}

	private void unavailableLink(String name) {
		SavedFile local = savedFile(name);
		String action = local == null ? "" : local.hidden ? " Restore the clip to upload again." : " Choose Upload again in the panel.";
		toast.show("Link unavailable." + action, ClipToast.AMBER);
	}

	void copyExistingLink(String name, String title) {
		Filepath from = folder;
		if (from == null || !enabled) return;
		var link = links.verifying(name);
		if (link == null) return;
		int generation = uiGeneration;
		toast.hold("Checking link…", ClipToast.AMBER);
		onNetwork(() -> {
			ClipLinks.Kept checked;
			try { checked = share(from).checkLink(link); } catch (IOException | RuntimeException e) {
				links.cancel(name);
				toast.show("Could not check the link. Try again.", ClipToast.AMBER);
				return;
			}
			if (!enabled || generation != uiGeneration || links.kept(name) != link) { links.cancel(name); return; }
			links.checked(link, checked);
			if (checked == null) { unavailableLink(name); return; }
			if (checked != link) {
				keepLinks(from);
				if (link.ownerKey != null) refreshAccount();
			}
			copyLink(checked.url, title);
		});
	}

	private void copyLink(String url, String title) {
		try { clipboard.accept(url); }
		catch (IllegalStateException | java.awt.HeadlessException | SecurityException unavailable) {
			toast.show("Link ready. Could not copy it.", ClipToast.AMBER);
			return;
		}
		toast.show("Link copied", ClipToast.GREEN);
		clipNotice("Link copied: " + title, " (paste it to share the clip)");
	}

	private SavedFile savedFile(String name) {
		for (var file : savedClips) { if (file.name.equals(name)) { return file; } }
		for (var file : saved) { if (file.name.equals(name)) { return file; } }
		return null;
	}

	private void readLinks(Filepath into) {
		var kept = into.joinSegment(ClipLinks.FILE);
		if (!kept.exists()) return;
		try (java.io.InputStream in = kept.openInputStream()) {
			links.read(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), gson);
		} catch (java.io.IOException | RuntimeException e) {
			log.warn("Could not read the kept clip links", e);
			return;
		}
		List<SavedFile> earlier = new ArrayList<>();
		for (var link : links.saved()) {
			boolean listed = false;
			for (var file : savedClips) { if (file.name.equals(link.name)) { listed = true; } }
			if (listed) continue;
			try {
				var where = RecordingFolders.resolve(into, link.subfolder);
				if (where == null) continue;
				var local = where.joinSegment(link.name);
				if (!local.isFile()) continue;
				var clip = new SavedFile(link.name, link.seconds, link.title, link.hasMicrophone).at(local);
				clip.hidden = link.hidden;
				earlier.add(clip);
			}
		catch (RuntimeException unavailable) { /* A missing local file leaves the live link under Shared links. */ }
		}
		savedClips.addAll(0, earlier);
	}

	private void keepLinks(Filepath into) {
		Filepath kept = into.joinSegment(ClipLinks.FILE), draft = into.joinSegment(ClipLinks.FILE + ".draft");
		try {
			try (java.io.OutputStream out = draft.openOutputStream()) {
				out.write(links.toJson(gson).getBytes(java.nio.charset.StandardCharsets.UTF_8));
			}
			draft.moveTo(kept, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		} catch (java.io.IOException | RuntimeException e) {
			log.warn("Could not keep the clip links", e);
		}
	}

	private ClipShare.Answer send(String method, String url, Map<String, String> headers, byte[] body) throws java.io.IOException {
		okhttp3.Request.Builder request = new okhttp3.Request.Builder().url(url);
		String type = null;
		for (var header : headers.entrySet()) {
			if ("content-type".equalsIgnoreCase(header.getKey())) { type = header.getValue(); }
			else { request.header(header.getKey(), header.getValue()); }
		}
		request.method(method, body == null ? null : okhttp3.RequestBody.create(type == null ? null : okhttp3.MediaType.parse(type), body));
		okhttp3.OkHttpClient direct = okHttpClient.newBuilder().cache(null).followRedirects(false).followSslRedirects(false).build();
		okhttp3.Call call = direct.newCall(request.build());
		if (url.startsWith(ClipShare.SITE + "/api/recordings/") && url.endsWith("/poster")) {
			call.timeout().timeout(3, TimeUnit.SECONDS);
		}
		try (okhttp3.Response response = call.execute()) {
			okhttp3.ResponseBody answer = response.body();
			return new ClipShare.Answer(response.code(), answer == null ? "" : answer.string());
		}
	}

	private void clipNotice(String highlighted, String rest) { if (config.clipChatMessage()) say(highlighted, rest); }

	private void say(String highlighted, String rest) {
		if (chatMessageManager == null) return;
		chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatMessageType.CONSOLE)
			.runeLiteFormattedMessage(new ChatMessageBuilder()
				.append(ChatColorType.HIGHLIGHT).append(highlighted)
				.append(ChatColorType.NORMAL).append(rest)
				.build())
			.build());
	}

	void setManualBuffer(boolean on) { config.setClipManual(on); }

	void setRecordGameSounds(boolean on) { config.setRecordGameSounds(on); }
	void setRecordMicrophone(boolean on) { config.setRecordMicrophone(on); }
	void setMicTiming(int ms) { config.setMicTiming(ms); }
	Microphone microphone() { return microphone; }
	MicrophoneCheck microphoneCheck() { return microphoneCheck; }
	MicrophoneChoice microphoneChoice() { return microphoneChoice; }

	void selectMicrophone(String id) {
		Filepath into = folder;
		if (!enabled || into == null) return;
		cancelMicTest();
		microphoneChoice.select(microphone, id);
		executor.execute(() -> microphoneChoice.save(into, microphone));
	}

	void testMicrophone() {
		var request = new Object();
		synchronized (microphoneCheck) { pendingCheck = request; }
		clientThread.invoke(() -> {
			synchronized (microphoneCheck) {
				if (pendingCheck != request) return;
				pendingCheck = null;
				if (!enabled || folder == null || microphoneChoice.blocked()) return;
				microphoneCheck.start(microphone);
			}
		});
	}

	void cancelMicTest() {
		synchronized (microphoneCheck) {
			pendingCheck = null;
			microphoneCheck.cancel();
		}
	}

	private void stopMicrophone() {
		cancelMicTest();
		microphone.enable(false);
	}

	void clipThat() {
		clientThread.invoke(() -> {
			OsrsCapture current = capture;
			if (current != null && current.recording() && current.clipMark(config.clipSeconds())) clippedAt = nanos.getAsLong();

			if (loggedIn) clips.clipKey();
		});
	}

	private String lightLabel() {
		if (microphoneCheck.active()) return "MIC TEST";
		long at = clippedAt;
		String label = at >= 0 && nanos.getAsLong() - at < CLIPPED_SHOWN_NANOS ? "CLIPPED" : "REC";
		if (!microphone.listening()) return label;
		return capture == null || !config.recordingLight() ? "MIC" : label + " + MIC";
	}

	private boolean lightShown() {
		OsrsCapture current = capture;
		return microphone.listening() || (config.recordingLight() && current != null && current.recording());
	}

	void chooseRecordOnLogin(boolean onLogin) {
		config.setRecordOnLogin(onLogin);
		config.setLoginChoiceMade(true);
	}

	static String clock(double seconds) {
		int s = (int) Math.max(0, seconds);
		return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s/3600, s/60 % 60, s % 60)
			: String.format(Locale.ROOT, "%d:%02d", s/60, s % 60);
	}

	private boolean resumes() { return enabled && !stopped && (manual || continuing || config.recordOnLogin()); }

	private boolean wantsRecording() {
		return resumes() && client.getGameState() == GameState.LOGGED_IN && (!config.fightsOnly() || (fight != null && !fightOverLimit));
	}

	private void watchFights() {
		String list = config.fightNames();
		if (!list.equals(fightList)) {
			fightList = list;
			fightNames = fightNames(list);
		}
		long now = nanos.getAsLong();
		String near = null;
		int id = -1;
		var view = client.getTopLevelWorldView();
		if (!fightNames.isEmpty() && view != null && client.getGameState() == GameState.LOGGED_IN) {
			for (var npc : view.npcs()) {
				String name = npc == null || npc.getName() == null ? null : Text.removeTags(npc.getName());
				if (name != null && fightNames.contains(name.toLowerCase(Locale.ROOT))) {
					near = name;
					id = npc.getId();
					break;
				}
			}
		}
		OsrsCapture current = capture;
		if (near != null) {
			if (fight == null) {
				fight = near;
				fightNpc = id;
				fightStarted = now;
				if (current != null) current.fight(near, id, true);
			}
			fightSeen = now;
			if (now - fightStarted > FIGHT_LIMIT_NANOS) fightOverLimit = true;
		} else if (fight != null && now - fightSeen > FIGHT_LINGER_NANOS) {
			if (current != null) current.fight(fight, fightNpc, false);
			fight = null;
			fightNpc = -1;
			fightOverLimit = false;
		}
	}

	static Set<String> fightNames(String list) {
		Set<String> names = new HashSet<>();
		for (var name : list.split(",")) {
			String trimmed = name.trim().toLowerCase(Locale.ROOT);
			if (!trimmed.isEmpty()) names.add(trimmed);
		}
		return names;
	}

	static String fileStem(String playerName, String boss) {
		String who = slug(playerName);
		String what = slug(boss);
		String when = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"));
		return "osrs-" + when + (who.isEmpty() ? "" : "-" + who) + (what.isEmpty() ? "" : "-" + what);
	}

	private static String slug(String text) {
		return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
	}

	private void changeScene() {
		var view = client.getTopLevelWorldView();
		sceneIdentity = SceneIdentity.of(view);
		OsrsCapture current = capture;
		if (current != null) current.sceneChanged(view);
		clips.sceneChanged(view);
		rediscover = true;
	}

	private void beginCapture() {
		if (!wantsRecording() || capture != null || pendingSave != null || handingOff || folder == null) return;
		var me = client.getLocalPlayer();
		var view = client.getTopLevelWorldView();
		if (view == null || me == null) return;
		sceneIdentity = SceneIdentity.of(view);
		String dimension = sceneIdentity.dimension();
		if (series == null) {
			series = UUID.randomUUID().toString();
			nextPart = 1;
			earlier = 0;
			pseudonyms.clear();
		}

		Recorder recorder = new MccrFileRecorder(gson, recordingFolder(), () -> {
			var who = client.getLocalPlayer();
			return fileStem(who == null ? null : who.getName(), config.fightsOnly() ? fight : null);
		}, executor);
		OsrsCapture next = new OsrsCapture(client, recorder, config, dimension, me.getName(), client.getWorld(),
			series, nextPart++, pseudonyms, config.chunkMinutes()*60.0);
		next.session().clock(nanos, Instant::now);
		next.account(accountKey());
		next.fightOnStart(fight, fightNpc);
		capture = next;
		continuing = true;
		rediscover = true;
		notice = "Recording.";
		next.start().whenComplete((ignored, throwable) -> {
			if (throwable != null) {
				notice = "Could not start the recording file: " + rootMessage(throwable);
				log.debug("capture open failed", throwable);
			}
		});
	}

	private String accountKey() {
		String salt = config.accountSalt();
		if (salt == null || salt.isEmpty()) {
			salt = AccountKey.newSalt();
			config.setAccountSalt(salt);
		}
		return AccountKey.of(salt, client.getAccountHash());
	}

	private CompletableFuture<Void> endCapture(String reason, boolean openStudio) {
		OsrsCapture current = capture;
		drainMicrophone();
		capture = null;
		if (!clips.ready() && !microphoneCheck.active()) microphone.enable(false);
		if (current == null) return save;
		pendingSave = current;
		handingOff = true;
		var finishing = current.finish(reason, openStudio, true);
		earlier += current.seconds();
		return watchSave(current, finishing);
	}

	private CompletableFuture<Void> watchSave(OsrsCapture current, CompletableFuture<Void> result) {
		save = result.whenComplete((ignored, throwable) -> {
			if (throwable == null) {
				if (current.recorder().state() == Recorder.State.COMPLETE) {
					SavedFile part = new SavedFile(fileName(current.recorder(), "recording " + current.part()),
						current.seconds(), null, current.hasMicrophone());
					if (current.recorder() instanceof MccrFileRecorder) part.at(((MccrFileRecorder) current.recorder()).path());
					saved.add(part);
				}
				pendingSave = null;
				notice = current.recorder().state() == Recorder.State.IDLE
					? "Recording cancelled before the first scene." : "Recording saved.";
			} else {
				notice = "Recording paused: retry saving or discard the unsaved recording.";
				log.warn("Could not save recording", throwable);
			}
			handingOff = false;
		});
		return save;
	}

	private static String fileName(Recorder recorder, String otherwise) {
		Filepath path = recorder instanceof MccrFileRecorder ? ((MccrFileRecorder) recorder).path() : null;
		return path == null ? otherwise : path.getFileName().toString();
	}

	private static String rootMessage(Throwable throwable) {
		Throwable cause = throwable;
		while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
		return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
	}

	private static BufferedImage icon() {
		var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		var flame = new Path2D.Float();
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
		var play = new Path2D.Float();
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
