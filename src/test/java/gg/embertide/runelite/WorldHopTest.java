package gg.embertide.runelite;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import javax.sound.sampled.TargetDataLine;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuEntry;
import net.runelite.api.Player;
import net.runelite.api.Scene;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Skill;
import net.runelite.api.Tile;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.SoundEffectPlayed;
import net.runelite.api.events.StatChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.HotkeyListener;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.mockito.stubbing.Answer;

/** Drive RuneLite's events and read back the actual compressed recordings. */
@RunWith(MockitoJUnitRunner.class)
public class WorldHopTest
{
	@Mock private Client client;
	@Mock private ClientThread clientThread;
	@Mock private EmbertideConfig config;
	@Mock private ScheduledExecutorService executor;
	@Mock private Filepath folder;
	@Mock private Player player;
	@InjectMocks private EmbertidePlugin plugin;
	private final Gson gson = new Gson();
	private final ByteArrayOutputStream file = new ByteArrayOutputStream();
	private long seconds;

	@Before
	public void start() throws Exception
	{
		set("enabled", true);
		set("gson", gson);
		plugin.nanos = () -> TimeUnit.SECONDS.toNanos(seconds);
		Answer<Void> run = call -> { call.getArgument(0, Runnable.class).run(); return null; };
		doAnswer(run).when(clientThread).invoke(any(Runnable.class));
		doAnswer(run).when(executor).execute(any(Runnable.class));
		when(folder.joinSegment(anyString())).thenReturn(folder);
		when(folder.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenReturn(file);
		when(folder.getFileName()).thenReturn("clip.e4d");
		when(config.fightNames()).thenReturn("");
		when(config.clipDeaths()).thenReturn(true);
		when(config.clipBefore()).thenReturn(20);
		when(config.clipAfter()).thenReturn(5);
		when(config.accountSalt()).thenReturn("test");
		WorldView view = mock(WorldView.class);
		IndexedObjectSet<?> empty = mock(IndexedObjectSet.class);
		when(empty.iterator()).thenAnswer(call -> Collections.emptyIterator());
		doReturn(empty).when(view).npcs();
		doReturn(empty).when(view).players();
		when(client.getTopLevelWorldView()).thenReturn(view);
		when(client.getLocalPlayer()).thenReturn(player);
		when(player.getWorldLocation()).thenReturn(new WorldPoint(3200, 3200, 0));
		when(client.getAccountHash()).thenReturn(42L);
		when(client.getWorld()).thenReturn(301);
		state(GameState.LOGGED_IN);
		tick(0);
		assertTrue(plugin.panelState().canClip);
		assertFalse(plugin.panelState().recording);
	}

	private void set(String field, Object value) throws Exception
	{
		Field f = EmbertidePlugin.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(plugin, value);
	}

	private void state(GameState state)
	{
		when(client.getGameState()).thenReturn(state);
		GameStateChanged event = new GameStateChanged();
		event.setGameState(state);
		plugin.onGameStateChanged(event);
	}

	private void tick(long at)
	{
		seconds = at;
		plugin.onGameTick(new GameTick());
	}

	private List<JsonObject> rows() throws IOException
	{
		assertEquals(1, plugin.panelState().clips.size());
		return rows(file);
	}

	private List<JsonObject> rows(ByteArrayOutputStream file) throws IOException
	{
		try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(file.toByteArray())))
		{
			var reader = new gg.embertide.runelite.viewer.RawRecordingReader(gson, in);
			List<JsonObject> result = new java.util.ArrayList<>();
			for (JsonObject row; (row = reader.next()) != null; ) result.add(row);
			return result;
		}
	}

	private static long count(List<JsonObject> rows, String type)
	{
		return rows.stream().filter(row -> type.equals(row.get("type").getAsString())).count();
	}

	private static List<JsonObject> payloads(List<JsonObject> rows, String type)
	{
		return rows.stream().filter(row -> type.equals(row.get("type").getAsString()))
			.map(row -> row.getAsJsonObject("payload")).collect(Collectors.toList());
	}

	@Test
	public void watchReplayAppearsOnlyAfterEachSaveRegardlessOfTrigger() throws Exception
	{
		ChatMessageManager chat = mock(ChatMessageManager.class);
		set("chatMessageManager", chat);
		when(config.clipChatMessage()).thenReturn(true);
		when(config.clipPlugins()).thenReturn(true);
		tick(1);
		plugin.clipThat();
		tick(2);
		org.mockito.Mockito.verifyNoInteractions(chat);
		tick(6);
		tick(7);
		plugin.onActorDeath(new ActorDeath(player));
		tick(8);
		tick(12);
		tick(13);
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip", Map.of("title", "New best")));
		tick(14);
		tick(18);
		when(config.clipChatMessage()).thenReturn(false);
		tick(19);
		plugin.clipThat();
		tick(20);
		tick(24);
		List<EmbertidePlugin.SavedFile> clips = plugin.panelState().clips;
		assertEquals(4, clips.size());
		ArgumentCaptor<QueuedMessage> notices = ArgumentCaptor.forClass(QueuedMessage.class);
		verify(chat, org.mockito.Mockito.times(3)).queue(notices.capture());
		for (int i = 0; i < 3; i++)
		{
			String text = notices.getAllValues().get(i).getRuneLiteFormattedMessage();
			assertTrue(text.contains("Watch replay"));
			assertTrue(text.endsWith(clips.get(i).title));
		}
	}

	@Test
	public void manualBufferAloneKeepsRecentPlayForTheHotkey() throws Exception
	{
		assertTrue(mock(EmbertideConfig.class, org.mockito.Mockito.CALLS_REAL_METHODS).clipManual());
		when(config.clipDeaths()).thenReturn(false);
		tick(1);
		assertFalse(plugin.panelState().canClip);
		assertTrue(plugin.panelState().showManualBuffer);
		plugin.setManualBuffer(true);
		verify(config).setClipManual(true);
		when(config.clipManual()).thenReturn(true);
		tick(2);
		assertTrue(plugin.panelState().canClip);
		assertTrue(plugin.panelState().manualBuffer);
		assertFalse(plugin.panelState().recording);
		plugin.onActorDeath(new ActorDeath(player));
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip"));
		tick(3);
		tick(8);
		assertEquals(0, file.size());
		Field key = EmbertidePlugin.class.getDeclaredField("clipKey");
		key.setAccessible(true);
		((HotkeyListener) key.get(plugin)).hotkeyPressed();
		tick(9);
		tick(12);
		assertTrue(plugin.panelState().clips.isEmpty());
		tick(13);
		JsonObject clip = rows().get(0).getAsJsonObject("clip");
		assertEquals("clip_key", clip.get("reason").getAsString());
		assertEquals(6, clip.get("at_s").getAsDouble(), 0.001);
		assertEquals(5, clip.get("after_s").getAsInt());
		assertFalse(plugin.panelState().recording);
	}

	@Test
	public void waitingAtTheWelcomeScreenIsNotRecordedPlay() throws Exception
	{
		state(GameState.LOGIN_SCREEN);
		Widget screen = mock(Widget.class);
		when(client.getWidget(InterfaceID.WelcomeScreen.UNIVERSE)).thenReturn(screen);
		TargetDataLine input = mock(TargetDataLine.class);
		when(input.isOpen()).thenReturn(true);
		Microphone microphone = new Microphone(plugin.nanos, () -> input);
		set("microphone", microphone);
		when(config.recordMicrophone()).thenReturn(true);
		try
		{
			state(GameState.LOGGED_IN);
			tick(1);
			tick(45);
			plugin.onClientTick(new ClientTick());
			assertFalse(plugin.panelState().canClip);
			assertEquals(Microphone.Status.OFF, microphone.status());
			when(screen.isHidden()).thenReturn(true);
			tick(46);
			plugin.onClientTick(new ClientTick());
			verify(input, timeout(2000).atLeastOnce()).available();
			tick(52);
			assertTrue(plugin.panelState().canClip);
			assertEquals(6, plugin.panelState().clipHistory);
		}
		finally { microphone.enable(false); }
	}

	private SceneTilePaint paintedTile()
	{
		var view = client.getTopLevelWorldView();
		var scene = mock(Scene.class);
		var tile = mock(Tile.class);
		var paint = mock(SceneTilePaint.class);
		when(view.getScene()).thenReturn(scene);
		when(scene.getTiles()).thenReturn(new Tile[][][]{{{tile}}});
		when(tile.getSceneTilePaint()).thenReturn(paint);
		return paint;
	}

	@Test
	public void lastBoatUnloadsOnAnEmptyTickAndCanReturnUnderTheSameId() throws IOException
	{
		WorldView view = client.getTopLevelWorldView();
		WorldView deck = mock(WorldView.class);
		WorldEntity boat = mock(WorldEntity.class);
		Scene scene = mock(Scene.class);
		when(boat.getWorldView()).thenReturn(deck);
		when(deck.getId()).thenReturn(7);
		when(deck.getSizeX()).thenReturn(1);
		when(deck.getSizeY()).thenReturn(1);
		when(deck.getScene()).thenReturn(scene);
		when(scene.getTiles()).thenReturn(new Tile[4][1][1]);
		List<WorldEntity> loaded = new ArrayList<>();
		IndexedObjectSet<?> entities = mock(IndexedObjectSet.class);
		when(entities.iterator()).thenAnswer(call -> loaded.iterator());
		doReturn(entities).when(view).worldEntities();
		plugin.startRecording();
		loaded.add(boat);
		tick(1);
		tick(2); // A stationary boat is still loaded.
		doReturn(null).when(view).worldEntities();
		tick(3); // An unavailable view cannot confirm an unload.
		doReturn(entities).when(view).worldEntities();
		loaded.clear();
		tick(4);
		tick(5); // No duplicate removal while the sea stays empty.
		loaded.add(boat);
		tick(6);
		plugin.stopRecording();

		List<JsonObject> session = rows(file);
		List<JsonObject> boats = payloads(session, RowTypes.BOAT);
		assertEquals(List.of("scene", "gone", "scene"), boats.stream()
			.map(row -> row.get("scope").getAsString()).filter(scope -> !scope.equals("ground")).collect(Collectors.toList()));
		assertEquals(8, boats.stream().filter(row -> row.get("scope").getAsString().equals("ground")).count());
		assertTrue(boats.stream().allMatch(row -> row.get("boat").getAsString().equals("boat:7")));
		// Each tick writes the player's position immediately after the boat scan.
		assertEquals(3, session.stream().takeWhile(row -> !RowTypes.BOAT.equals(row.get("type").getAsString())
			|| !"gone".equals(row.getAsJsonObject("payload").get("scope").getAsString()))
			.filter(row -> RowTypes.POSITION.equals(row.get("type").getAsString())).count());
	}

	@Test
	public void simultaneousStartsReadTerrainOnceAndSaveTwoCompleteBaselines() throws IOException
	{
		state(GameState.LOGIN_SCREEN);
		var paint = paintedTile();
		when(paint.getSwColor()).thenReturn(42);
		var recording = new ByteArrayOutputStream();
		when(folder.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenReturn(recording, file);
		state(GameState.LOGGED_IN);
		plugin.startRecording();
		tick(1);
		verify(paint).getSwColor();
		tick(2);
		plugin.clipThat();
		tick(3);
		tick(7);
		plugin.stopRecording();

		var session = rows(recording);
		var clip = rows();
		assertFalse(session.get(0).has("clip"));
		assertTrue(clip.get(0).has("clip"));
		var terrain = payloads(session, RowTypes.GROUND);
		assertEquals(4, terrain.size());
		var column = terrain.get(0).getAsJsonArray("tiles").get(0).getAsJsonArray();
		assertEquals(42, column.get(0).getAsJsonArray().get(0).getAsInt());
		assertEquals(terrain, payloads(clip, RowTypes.GROUND));
	}

	@Test
	public void recordingStartingOnALaterTickReadsTheCurrentTerrain()
	{
		state(GameState.LOGIN_SCREEN);
		var paint = paintedTile();
		state(GameState.LOGGED_IN);
		tick(1);
		clearInvocations(paint);
		plugin.startRecording();
		tick(2);
		verify(paint).getSwColor();
		plugin.stopRecording();
	}

	@Test
	public void rollingClipsRebuildTerrainAfterLoadingEvenWhenTheSceneIsReused()
	{
		state(GameState.LOGIN_SCREEN);
		var paint = paintedTile();
		state(GameState.LOGGED_IN);
		tick(1);
		verify(paint).getSwColor();
		clearInvocations(paint);
		tick(61);
		tick(62); // The next checkpoint reuses the same terrain.
		verify(paint, never()).getSwColor();
		state(GameState.LOADING);
		state(GameState.LOGGED_IN);
		tick(63);
		verify(paint).getSwColor();
		clearInvocations(paint);
		state(GameState.LOGIN_SCREEN);
		state(GameState.LOGGED_IN);
		tick(64);
		verify(paint).getSwColor();
	}

	@Test
	public void bufferShowsPlayTimeThroughRotationAndAHop()
	{
		assertEquals(0, plugin.panelState().clipHistory);
		tick(7);
		assertEquals(7, plugin.panelState().clipHistory);
		tick(21);
		tick(40);
		// Available lead-in is capped at the requested length, even before rotation.
		assertEquals(20, plugin.panelState().clipHistory);
		tick(41);
		assertEquals(20, plugin.panelState().clipHistory);
		state(GameState.HOPPING);
		seconds = 45;
		state(GameState.LOGGED_IN);
		tick(47);
		assertEquals(20, plugin.panelState().clipHistory);
		state(GameState.LOGIN_SCREEN);
		assertEquals(0, plugin.panelState().clipHistory);
	}

	@Test
	public void longLookbackKeepsRoomForTheFullTailOnDeath() throws IOException
	{
		when(config.clipBefore()).thenReturn(60);
		when(config.clipAfter()).thenReturn(30);
		for (int t = 1; t <= 112; t++) { tick(t); }
		assertTrue(plugin.panelState().clipHistory >= 60);
		plugin.onActorDeath(new ActorDeath(player));
		tick(113);
		tick(141);
		assertTrue(plugin.panelState().clips.isEmpty());
		tick(142);
		JsonObject clip = rows().get(0).getAsJsonObject("clip");
		assertEquals("death", clip.get("reason").getAsString());
		double before = clip.get("at_s").getAsDouble();
		assertTrue(before >= 60);
		assertEquals(before + 30, plugin.panelState().clips.get(0).seconds, 0.001);
	}

	private void disableManualBuffer()
	{
		when(config.clipManual()).thenReturn(false);
		ConfigChanged event = new ConfigChanged();
		event.setGroup(EmbertideConfig.GROUP);
		event.setKey("clipManual");
		event.setNewValue("false");
		plugin.onConfigChanged(event);
	}

	@Test
	public void stoppingManualBufferClosesTheMicrophoneAndFinishesOnlyAnActiveClip() throws Exception
	{
		when(config.clipDeaths()).thenReturn(false);
		when(config.clipManual()).thenReturn(true);
		when(config.recordMicrophone()).thenReturn(true);
		TargetDataLine input = mock(TargetDataLine.class);
		when(input.isOpen()).thenReturn(true);
		Microphone mic = new Microphone(plugin.nanos, () -> input);
		set("microphone", mic);
		try
		{
			tick(1);
			plugin.onClientTick(new ClientTick());
			verify(input, timeout(2000).atLeastOnce()).available();
			assertTrue(plugin.panelState().text.contains("Microphone on for clips"));
			plugin.clipThat();
			tick(2);
			disableManualBuffer();
			verify(input, timeout(2000)).close();
			assertFalse(plugin.panelState().canClip);
			assertEquals(1, plugin.panelState().clips.size());
			assertFalse(plugin.panelState().clips.get(0).hasMicrophone);
			plugin.clipThat();
			tick(3);
			tick(10);
			assertEquals(1, plugin.panelState().clips.size());
		}
		finally { mic.enable(false); }
	}

	@Test
	public void disablingManualBufferLeavesOtherTriggersReady() throws IOException
	{
		when(config.clipManual()).thenReturn(true);
		tick(1);
		disableManualBuffer();
		assertFalse(plugin.panelState().showManualBuffer);
		assertTrue(plugin.panelState().canClip);
		plugin.onActorDeath(new ActorDeath(player));
		tick(2);
		tick(6);
		assertEquals("death", rows().get(0).getAsJsonObject("clip").get("reason").getAsString());
	}

	@Test
	public void pvpAloneSavesOnlyCreditedKillsAtTheDeathTime() throws IOException
	{
		when(config.clipDeaths()).thenReturn(false);
		tick(1);
		assertFalse(plugin.panelState().canClip);
		when(config.clipPvpKills()).thenReturn(true);
		when(client.getVarbitValue(VarbitID.INSIDE_WILDERNESS)).thenReturn(1);
		when(client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS)).thenReturn(8);
		tick(2);
		tick(3);
		assertTrue(plugin.panelState().canClip);
		assertFalse(plugin.panelState().showManualBuffer);
		assertFalse(plugin.panelState().recording);
		plugin.onActorDeath(new ActorDeath(player));
		plugin.onActorDeath(new ActorDeath(mock(Player.class)));
		tick(4);
		tick(5);
		assertEquals(0, file.size());
		Player opponent = mock(Player.class);
		plugin.onActorDeath(new ActorDeath(opponent));
		plugin.onActorDeath(new ActorDeath(opponent));
		tick(6);
		when(client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS)).thenReturn(9);
		tick(7);
		tick(9);
		assertTrue(plugin.panelState().clips.isEmpty());
		tick(10);
		tick(15);
		List<JsonObject> result = rows();
		JsonObject clip = result.get(0).getAsJsonObject("clip");
		assertEquals("pvp_kill", clip.get("reason").getAsString());
		assertEquals("PvP kill", clip.get("title").getAsString());
		assertEquals(3, clip.get("at_s").getAsDouble(), 0.001);
		assertEquals(5, clip.get("after_s").getAsInt());
		assertEquals("PvP kill", plugin.panelState().clips.get(0).title);
		assertEquals(8, plugin.panelState().clips.get(0).seconds, 0.001);
		assertEquals(1, count(result, "mccr.capture_end"));
		verify(folder).joinSegment(matches("osrs-.*-clip-pvp-kill-[a-f0-9-]{36}\\.e4d"));
	}

	@Test
	public void simultaneousPvpKillAndManualClipKeepTheirOwnHistoryAndEventTimes() throws Exception
	{
		// This integration scenario needs the recorder's long history as well as the kill detector.
		org.junit.Assume.assumeTrue("Requires a five-minute clip buffer",
			EmbertideConfig.class.getMethod("clipBefore").getAnnotation(net.runelite.client.config.Range.class).max() >= 300);
		List<ByteArrayOutputStream> files = new ArrayList<>();
		when(folder.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenAnswer(call ->
		{
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			files.add(output);
			return output;
		});
		when(config.clipDeaths()).thenReturn(false);
		when(config.clipPvpKills()).thenReturn(true);
		when(client.getVarbitValue(VarbitID.INSIDE_WILDERNESS)).thenReturn(1);
		when(client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS)).thenReturn(12);
		for (int at = 1; at <= 310; at++)
		{
			tick(at);
			// The first stat predates both windows. Only the five-minute replay should contain the second.
			if (at == 3 || at == 12) { plugin.onStatChanged(new StatChanged(Skill.FISHING, 100, at, 2)); }
		}
		assertTrue(files.isEmpty());
		plugin.clipThat();
		Player opponent = mock(Player.class);
		plugin.onActorDeath(new ActorDeath(opponent));
		plugin.onActorDeath(new ActorDeath(opponent));
		tick(311);
		when(client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS)).thenReturn(13);
		tick(312);
		tick(314);
		assertTrue(plugin.panelState().clips.isEmpty());
		tick(315);
		assertEquals(2, plugin.panelState().clips.size());
		tick(322);
		assertEquals(2, files.size());
		Map<String, List<JsonObject>> clips = new HashMap<>();
		for (ByteArrayOutputStream output : files)
		{
			// Read both gzip files through RuneLite's replay parser as well as checking the event rows.
			new gg.embertide.runelite.viewer.PartyClip(gson, output.toByteArray());
			List<JsonObject> events = rows(output);
			JsonObject clip = events.get(0).getAsJsonObject("clip");
			String reason = clip.get("reason").getAsString();
			clips.put(reason, events);
			double before = "pvp_kill".equals(reason) ? 300 : 20;
			assertEquals(before, clip.get("at_s").getAsDouble(), 0.001);
			assertEquals(5, clip.get("after_s").getAsInt());
			assertEquals(1, count(events, "osrs.clip_mark"));
			JsonObject mark = events.stream().filter(row -> "osrs.clip_mark".equals(row.get("type").getAsString())).findFirst().orElseThrow();
			assertEquals(before, mark.get("elapsed_s").getAsDouble(), 0.001);
			assertEquals(1, count(events, "mccr.capture_end"));
			assertEquals(before + 5, events.get(events.size() - 1).get("elapsed_s").getAsDouble(), 0.001);
		}
		assertEquals(java.util.Set.of("pvp_kill", "clip_key"), clips.keySet());
		assertEquals(0, count(clips.get("clip_key"), "osrs.stat"));
		assertEquals(1, count(clips.get("pvp_kill"), "osrs.stat"));
		JsonObject stat = clips.get("pvp_kill").stream().filter(row -> "osrs.stat".equals(row.get("type").getAsString())).findFirst().orElseThrow();
		assertEquals(2, stat.get("elapsed_s").getAsDouble(), 0.001);
	}

	@Test
	public void fullRecordingAndMultipleRollingCapturesDoNotMultiplyCredits() throws IOException
	{
		ByteArrayOutputStream recording = new ByteArrayOutputStream();
		when(folder.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenReturn(recording, file);
		plugin.startRecording();
		when(config.clipPvpKills()).thenReturn(true);
		when(client.getVarbitValue(VarbitID.INSIDE_WILDERNESS)).thenReturn(1);
		tick(1);
		tick(2);
		tick(22);
		plugin.onActorDeath(new ActorDeath(mock(Player.class)));
		when(client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS)).thenReturn(1);
		tick(23);
		tick(27);
		plugin.stopRecording();
		assertFalse(rows(recording).get(0).has("clip"));
		assertEquals("pvp_kill", rows().get(0).getAsJsonObject("clip").get("reason").getAsString());
	}

	@Test
	public void hoppingOrTurningPvpOffDropsPendingKillEvidence()
	{
		when(config.clipPvpKills()).thenReturn(true);
		when(client.getVarbitValue(VarbitID.INSIDE_WILDERNESS)).thenReturn(1);
		tick(1);
		tick(2);
		plugin.onActorDeath(new ActorDeath(mock(Player.class)));
		state(GameState.HOPPING);
		state(GameState.LOGGED_IN);
		when(client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS)).thenReturn(1);
		tick(3);
		tick(4);
		plugin.onActorDeath(new ActorDeath(mock(Player.class)));
		when(config.clipPvpKills()).thenReturn(false);
		tick(5);
		when(config.clipPvpKills()).thenReturn(true);
		when(client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS)).thenReturn(2);
		tick(6);
		tick(12);
		assertTrue(plugin.panelState().clips.isEmpty());
		assertEquals(0, file.size());
	}

	@Test
	public void pluginMessagesAloneCanStartTheBufferAndNameTheSavedClip() throws IOException
	{
		when(config.clipDeaths()).thenReturn(false);
		tick(1);
		assertFalse(plugin.panelState().canClip);
		when(config.clipPlugins()).thenReturn(true);
		tick(2);
		assertTrue(plugin.panelState().canClip);
		tick(6);
		EventBus bus = new EventBus();
		bus.register(plugin);
		bus.post(new PluginMessage("3d-recorder", "clip", Map.of("title", "Inferno PB", "fileName", "Wave 69", "upload", true)));
		tick(7);
		tick(10);
		assertTrue(plugin.panelState().clips.isEmpty());
		tick(11);
		JsonObject header = rows().get(0);
		JsonObject clip = header.getAsJsonObject("clip");
		assertEquals("plugin", clip.get("reason").getAsString());
		assertEquals(4, clip.get("at_s").getAsDouble(), 0.001);
		assertEquals("Inferno PB", clip.get("title").getAsString());
		assertEquals("Inferno PB", header.getAsJsonObject("session").get("title").getAsString());
		verify(folder).joinSegment(matches("osrs-.*-clip-plugin-wave-69-[a-f0-9-]{36}\\.e4d"));
		EmbertidePlugin.SavedFile saved = plugin.panelState().clips.get(0);
		assertEquals("Inferno PB", saved.title);
		assertEquals(ClipLinks.Kind.NONE, plugin.linkState(saved.name).kind);
		assertFalse(plugin.panelState().recording);
	}

	private final List<Map<String, Object>> replies = new ArrayList<>();

	@Subscribe
	public void onPluginMessage(PluginMessage message)
	{
		if ("3d-recorder".equals(message.getNamespace()) && "clipResult".equals(message.getName()))
		{
			replies.add(message.getData());
		}
	}

	private EventBus requestBus() throws Exception
	{
		EventBus bus = new EventBus();
		set("eventBus", bus);
		bus.register(plugin);
		bus.register(this);
		doAnswer(call -> { call.getArgument(0, Runnable.class).run(); return null; })
			.when(clientThread).invokeLater(any(Runnable.class));
		when(config.clipPlugins()).thenReturn(true);
		when(config.clipPluginResults()).thenReturn(true);
		tick(1);
		return bus;
	}

	@Test
	public void overlappingRequestsGetTheSameFinishedFileAndNeverStartAnUpload() throws Exception
	{
		EventBus bus = requestBus();
		when(config.clipAfter()).thenReturn(15);
		plugin.clipThat();
		Map<String, Object> data = new HashMap<>(Map.of("requestId", "first", "upload", true));
		bus.post(new PluginMessage("3d-recorder", "clip", data));
		data.clear();
		tick(2);
		bus.post(new PluginMessage("3d-recorder", "clip", Map.of("requestId", "cooldown")));
		tick(11);
		bus.post(new PluginMessage("3d-recorder", "clip", Map.of("requestId", "second")));
		tick(12);
		tick(25);
		assertTrue(replies.isEmpty());
		tick(26);
		List<JsonObject> recording = rows();
		assertEquals("clip_key", recording.get(0).getAsJsonObject("clip").get("reason").getAsString());
		assertFalse(recording.toString().contains("requestId"));
		String clipId = recording.get(0).getAsJsonObject("session").get("id").getAsString();
		assertEquals(List.of(
			Map.of("requestId", "first", "status", "saved", "clipId", clipId, "fileName", "clip.e4d"),
			Map.of("requestId", "second", "status", "saved", "clipId", clipId, "fileName", "clip.e4d")), replies);
		assertEquals(ClipLinks.Kind.NONE, plugin.linkState("clip.e4d").kind);
	}

	@Test
	public void pluginCanReadSavedClipUntilFileAccessChanges() throws Exception
	{
		EventBus bus = requestBus();
		when(config.clipPluginFiles()).thenReturn(true);
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(file.toByteArray()));
		bus.post(new PluginMessage("3d-recorder", "clip", Map.of("requestId", "file", "includeFile", true)));
		tick(2);
		assertTrue(replies.isEmpty());
		tick(6);
		Callable<?> access = (Callable<?>) replies.get(0).get("openFile");
		when(client.isClientThread()).thenReturn(true);
		assertThrows(IOException.class, access::call);
		when(client.isClientThread()).thenReturn(false);
		try (InputStream stream = (InputStream) access.call())
		{
			assertArrayEquals(file.toByteArray(), stream.readAllBytes());
			ConfigChanged event = new ConfigChanged();
			event.setGroup(EmbertideConfig.GROUP);
			event.setKey("clipPluginFiles");
			plugin.onConfigChanged(event);
			assertThrows(IOException.class, stream::read);
			assertThrows(IOException.class, access::call);
		}
		assertEquals(ClipLinks.Kind.NONE, plugin.linkState("clip.e4d").kind);
	}

	@Test
	public void failedSaveRepliesWithoutAnExceptionMessageOrFile() throws Exception
	{
		EventBus bus = requestBus();
		doThrow(new IOException("private file path")).when(folder).moveTo(folder);
		bus.post(new PluginMessage("3d-recorder", "clip", Map.of("requestId", "wave-69")));
		tick(2);
		tick(6);
		assertEquals(List.of(Map.of("requestId", "wave-69", "status", "saveFailed")), replies);
		assertTrue(plugin.panelState().clips.isEmpty());
	}

	private static final String GUEST_RECORDING = "00000000-0000-4000-8000-000000000001";

	private void fakeGuestUploads(List<String> uploadSteps, List<byte[]> uploaded) throws Exception
	{
		set("clipShare", new ClipShare((method, url, headers, body) -> {
			uploadSteps.add(method);
			if ("HEAD".equals(method)) { return new ClipShare.Answer(200, "ready"); }
			if (url.endsWith("/devices")) { return new ClipShare.Answer(200, "{\"device_token\":\"device\"}"); }
			if (url.endsWith("/devices/status")) { return new ClipShare.Answer(200, "{\"connected\":false,\"expires_at\":9}"); }
			if (url.endsWith("/uploads")) { return new ClipShare.Answer(200, "{\"recording_id\":\"" + GUEST_RECORDING + "\",\"upload_id\":\"up\"}"); }
			if (url.endsWith("/read")) { return new ClipShare.Answer(200, "{\"recording_id\":\"" + GUEST_RECORDING
				+ "\",\"part\":\"archive\",\"expires_in\":60,\"url\":\"signed\"}"); }
			if (url.endsWith("/parts")) { return new ClipShare.Answer(200,
				"{\"url\":\"https://embertide-media.s3.us-east-1.amazonaws.com/part\",\"headers\":{}}"); }
			if ("PUT".equals(method)) { uploaded.add(body); return new ClipShare.Answer(200, null); }
			if (url.endsWith("/complete")) { return new ClipShare.Answer(200, "{\"status\":\"ready\"}"); }
			throw new AssertionError("Unexpected upload step");
		}, gson));
	}

	@Test
	public void switchingFoldersKeepsTheSavedClipBoundToTheOriginalFile() throws Exception
	{
		org.junit.rules.TemporaryFolder temp = new org.junit.rules.TemporaryFolder();
		temp.create();
		try
		{
			Filepath root = Filepath.Unchecked.getRooted(temp.newFolder("plugin").toPath());
			Filepath destination = Filepath.Unchecked.getRooted(temp.newFolder("captures").toPath());
			RecordingFolders locations = new RecordingFolders(root);
			locations.select(destination);
			set("folder", root);
			set("recordings", locations);
			tick(1);
			plugin.clipThat();
			tick(2);
			tick(6);
			EmbertidePlugin.SavedFile first = plugin.panelState().clips.get(0);
			assertEquals(destination.joinSegment(first.name), first.path);
			assertTrue(first.path.isFile());
			locations.select(root);
			// Even with an unrelated namesake, an upload must use the original path.
			Filepath namesake = root.joinSegment(first.name);
			namesake.write("other");
			List<byte[]> uploaded = new ArrayList<>();
			fakeGuestUploads(new ArrayList<>(), uploaded);
			set("network", executor);
			plugin.clipboard = url -> {};
			when(config.clipShareAgreed()).thenReturn(true);
			plugin.shareLastClip();
			assertEquals(1, uploaded.size());
			try (java.io.InputStream in = first.path.openInputStream())
			{
				assertArrayEquals(ClipShare.forUpload(in.readAllBytes(), gson, new ClipShare.Parts(false, false), null), uploaded.get(0));
			}
			assertTrue(root.joinSegment(ClipLinks.FILE).isFile());
			assertFalse(destination.joinSegment(ClipLinks.FILE).exists());
			assertEquals(RecordingFolders.EXTERNAL, plugin.keptLink(first.name).subfolder);
			plugin.deleteRecording(namesake, namesake.size(), namesake.getLastModifiedTime());
			assertTrue(first.path.isFile());
			assertEquals(1, plugin.panelState().clips.size());
		}
		finally { temp.delete(); }
	}

	@Test
	public void aStalledPreviewKeepsUploadOrderWithoutBlockingTheWorker() throws Exception
	{
		String rows = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'}\n"
			+ "{'type':'osrs.poses','elapsed_s':0,'payload':{'poses':[['player',80,80,0,0,0,-1,-1,0,-1,7]]}}\n"
			+ "{'type':'mccr.capture_end','elapsed_s':2}\n";
		try (GZIPOutputStream clip = new GZIPOutputStream(file))
		{
			clip.write(rows.replace('\'', '"').getBytes(StandardCharsets.UTF_8));
		}
		List<byte[]> uploaded = new ArrayList<>();
		fakeGuestUploads(new ArrayList<>(), uploaded);
		var tasks = new LinkedBlockingQueue<Runnable>();
		var worker = mock(ScheduledExecutorService.class);
		doAnswer(call -> { tasks.add(call.getArgument(0)); return null; }).when(worker).execute(any(Runnable.class));
		set("network", worker);
		plugin.clipboard = url -> {};
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipThumbnail()).thenReturn(true, false);
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(file.toByteArray()));
		when(folder.openOutputStream()).thenAnswer(call -> new ByteArrayOutputStream());
		set("savedClips", List.of(new EmbertidePlugin.SavedFile("first.e4d", 2, "First").at(folder),
			new EmbertidePlugin.SavedFile("second.e4d", 2, "Second").at(folder)));
		plugin.shareClip("first.e4d", "First");
		plugin.shareClip("second.e4d", "Second");
		tasks.remove().run();
		verify(clientThread).invokeLater(any(BooleanSupplier.class));
		assertTrue(tasks.isEmpty());
		assertTrue(uploaded.isEmpty());
		while (uploaded.size() < 2)
		{
			Runnable next = tasks.poll(3, TimeUnit.SECONDS);
			assertTrue("upload did not resume", next != null);
			next.run();
		}
		var parts = new ClipShare.Parts(false, false);
		assertArrayEquals(ClipShare.forUpload(file.toByteArray(), gson, parts, new byte[0]), uploaded.get(0));
		assertArrayEquals(ClipShare.forUpload(file.toByteArray(), gson, parts, null), uploaded.get(1));
	}

	@Test
	public void microphoneApprovalDoesNotCarryOverToTheNextAutomaticUpload() throws Exception
	{
		try (GZIPOutputStream clip = new GZIPOutputStream(file))
		{
			clip.write(("{\"type\":\"mccr.header\"}\n{\"type\":\"osrs.inventory\"}\n"
				+ "{\"type\":\"osrs.microphone\",\"payload\":{\"start_s\":0,\"pcm16le\":\"AQACAA==\"}}\n").getBytes(StandardCharsets.UTF_8));
		}
		List<byte[]> uploaded = new ArrayList<>();
		fakeGuestUploads(new ArrayList<>(), uploaded);
		set("network", executor);
		plugin.clipboard = url -> { };
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipShareScreen()).thenReturn(true);
		when(config.clipShareAsk()).thenReturn(true);
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(file.toByteArray()));
		when(folder.openOutputStream()).thenAnswer(call -> new ByteArrayOutputStream());

		set("savedClips", List.of(new EmbertidePlugin.SavedFile("first.e4d", 1, "First").at(folder),
			new EmbertidePlugin.SavedFile("second.e4d", 1, "Second").at(folder)));
		plugin.shareClip("first.e4d", "First");
		assertTrue(plugin.linkState("first.e4d").hasMicrophone);
		assertTrue(uploaded.isEmpty());
		plugin.answerLink("first.e4d", "First", true, true, true);
		plugin.shareClip("second.e4d", "Second", true);
		assertTrue(plugin.linkState("first.e4d").hasMicrophone);
		assertTrue(plugin.linkState("first.e4d").voiceIncluded);
		assertTrue(plugin.linkState("second.e4d").hasMicrophone);
		assertFalse(plugin.linkState("second.e4d").voiceIncluded);
		assertEquals(2, uploaded.size());
		assertArrayEquals(file.toByteArray(), uploaded.get(0));
		assertArrayEquals(ClipShare.forUpload(file.toByteArray(), gson, new ClipShare.Parts(true, false), null), uploaded.get(1));
	}

	@Test
	public void approvedUploadRepliesAndSendsOnlyToMatchingHooksEvenIfClipboardIsBusy() throws Exception
	{
		EventBus bus = requestBus();
		List<okhttp3.Request> sent = new ArrayList<>();
		ClipWebhooks routes = new ClipWebhooks(request -> {
			sent.add(request);
			throw new IllegalStateException("webhook unavailable");
		});
		assertTrue(routes.add("https://hooks.example.org/manual", java.util.Set.of("clip_key")));
		assertTrue(routes.add("https://hooks.example.org/plugins", java.util.Set.of("plugin")));
		set("webhooks", routes);
		set("network", executor);
		plugin.clipboard = url -> { throw new IllegalStateException("clipboard busy"); };
		when(config.clipShareEvery()).thenReturn(true);
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipShareAlwaysAsk()).thenReturn(true);
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(file.toByteArray()));
		when(folder.openOutputStream()).thenReturn(new ByteArrayOutputStream());
		List<String> uploadSteps = new ArrayList<>();
		fakeGuestUploads(uploadSteps, new ArrayList<>());
		bus.post(new PluginMessage("3d-recorder", "clip", Map.of("requestId", "pb", "webhook", "https://other.example.org")));
		tick(2);
		tick(6);
		assertEquals("saved", replies.get(0).get("status"));
		assertTrue(sent.isEmpty());
		assertTrue(uploadSteps.isEmpty());
		assertEquals(ClipLinks.Kind.ASKING, plugin.linkState("clip.e4d").kind);
		plugin.answerLink("clip.e4d", "Plugin clip", false, false, false);
		assertEquals(ClipLinks.Kind.READY, plugin.linkState("clip.e4d").kind);
		assertEquals("uploaded", replies.get(1).get("status"));
		assertEquals("pb", replies.get(1).get("requestId"));
		assertEquals(GUEST_RECORDING, replies.get(1).get("recordingId"));
		assertEquals(plugin.linkState("clip.e4d").url, replies.get(1).get("url"));
		plugin.shareLastClip();
		assertEquals(ClipLinks.Kind.READY, plugin.linkState("clip.e4d").kind);
		assertEquals(1, java.util.Collections.frequency(uploadSteps, "PUT"));
		assertEquals(1, sent.size());
		assertEquals("/plugins", sent.get(0).url().encodedPath());
		okio.Buffer body = new okio.Buffer();
		sent.get(0).body().writeTo(body);
		assertEquals(Map.of("content", replies.get(1).get("url")), gson.fromJson(body.readUtf8(), Map.class));
		assertEquals(2, replies.size());
	}

	@Test
	public void laterUploadCancellationRepliesUnlessPermissionWasRevoked() throws Exception
	{
		EventBus bus = requestBus();
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(file.toByteArray()));
		for (int i = 0; i < 2; i++)
		{
			file.reset(); // Each CREATE_NEW target starts empty.
			tick(1 + 10 * i);
			bus.post(new PluginMessage("3d-recorder", "clip", Map.of("requestId", "attempt-" + i)));
			tick(2 + 10 * i);
			tick(6 + 10 * i);
			plugin.shareLastClip();
			assertEquals(ClipLinks.Kind.ASKING, plugin.linkState("clip.e4d").kind);
			if (i == 1)
			{
				ConfigChanged event = new ConfigChanged();
				event.setGroup(EmbertideConfig.GROUP);
				event.setKey("clipPluginResults");
				event.setNewValue("false");
				plugin.onConfigChanged(event);
			}
			plugin.answerLink("clip.e4d", "Plugin clip", null, false, false);
		}
		assertEquals(List.of("saved", "uploadCancelled", "saved"),
			replies.stream().map(reply -> reply.get("status")).collect(Collectors.toList()));
	}

	@Test
	public void dinkClipsRequireExplicitOptInAndIgnoreNotificationContents() throws IOException
	{
		var loot = new PluginMessage("dinkplugin", "LOOT", Map.of("plainText", "Private", "requestId", "ignore", "includeFile", true));
		tick(1);
		plugin.onPluginMessage(loot);
		when(config.clipDink()).thenReturn(true);
		tick(2);
		for (String name : List.of("CHAT", "LOGIN", "TRADE", "GROUP_BANK_CONTENTS", "EXTERNAL_PLUGIN", "unknown"))
			plugin.onPluginMessage(new PluginMessage("dinkplugin", name));
		plugin.onPluginMessage(new PluginMessage("dink", "notify"));
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip"));
		tick(8);
		assertTrue(plugin.panelState().clips.isEmpty());
		plugin.onPluginMessage(loot);
		tick(10);
		plugin.onPluginMessage(new PluginMessage("dinkplugin", "KILL_COUNT"));
		tick(13);
		assertEquals(1, plugin.panelState().clips.size());
		assertEquals("Dink · loot", plugin.panelState().clips.get(0).title);
		assertEquals("dink", rows().get(0).getAsJsonObject("clip").get("reason").getAsString());
		when(config.clipDink()).thenReturn(false);
		tick(19);
		plugin.onPluginMessage(loot);
		tick(25);
		assertEquals(1, plugin.panelState().clips.size());
	}

	@Test
	public void pluginRequestsNeedOptInTheRightMessageAndALoggedInPlayer()
	{
		PluginMessage clip = new PluginMessage("3d-recorder", "clip");
		plugin.onPluginMessage(clip);
		tick(1);
		when(config.clipPlugins()).thenReturn(true);
		tick(2);
		plugin.onPluginMessage(new PluginMessage("other", "clip"));
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "upload"));
		tick(3);
		state(GameState.HOPPING);
		plugin.onPluginMessage(clip);
		state(GameState.LOGGED_IN);
		tick(4);
		state(GameState.LOGIN_SCREEN);
		plugin.onPluginMessage(clip);
		state(GameState.LOGGED_IN);
		tick(5);
		tick(11);
		assertEquals(0, file.size());
		assertTrue(plugin.panelState().clips.isEmpty());
	}

	@Test
	public void pluginCooldownDoesNotBlockManualClipsOrChangeAnOverlappingTitle() throws IOException
	{
		when(config.clipPlugins()).thenReturn(true);
		tick(1);
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip"));
		tick(4);
		plugin.clipThat();
		tick(6);
		assertTrue(plugin.panelState().clips.isEmpty()); // The key extended the clip until second 9.
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip", Map.of("title", "Too soon")));
		tick(9);
		assertEquals("Plugin clip", rows().get(0).getAsJsonObject("clip").get("title").getAsString());
		verify(folder).joinSegment(matches("osrs-.*-clip-plugin-[a-f0-9-]{36}\\.e4d"));
		tick(11);
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip", Map.of("title", "Next clip")));
		tick(12);
		tick(16);
		assertEquals(2, plugin.panelState().clips.size());
		assertEquals("Next clip", plugin.panelState().clips.get(1).title);
	}

	@Test
	public void loadingAndHoppingDoNotResetThePluginCooldown()
	{
		when(config.clipPlugins()).thenReturn(true);
		tick(1);
		PluginMessage request = new PluginMessage("3d-recorder", "clip");
		plugin.onPluginMessage(request);
		tick(2);
		state(GameState.LOADING);
		state(GameState.LOGGED_IN);
		tick(3);
		plugin.onPluginMessage(request);
		state(GameState.HOPPING);
		state(GameState.LOGGED_IN);
		tick(4);
		plugin.onPluginMessage(request);
		tick(6);
		assertEquals(1, plugin.panelState().clips.size());
	}

	@Test
	public void queuedPluginClipKeepsTheOriginalFieldsAndLiteralClipTitle() throws IOException
	{
		when(config.clipPlugins()).thenReturn(true);
		tick(1);
		List<Runnable> queued = new ArrayList<>();
		doAnswer(call -> queued.add(call.getArgument(0))).when(clientThread).invoke(any(Runnable.class));
		Map<String, Object> data = new HashMap<>(Map.of("title", "Clip", "fileName", "Wave 69"));
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip", data));
		data.clear();
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip"));
		assertEquals(1, queued.size());
		queued.get(0).run();
		tick(2);
		tick(6);
		assertEquals("Clip", rows().get(0).getAsJsonObject("clip").get("title").getAsString());
		assertEquals("Clip", plugin.panelState().clips.get(0).title);
		verify(folder).joinSegment(matches("osrs-.*-clip-plugin-wave-69-[a-f0-9-]{36}\\.e4d"));
	}

	@Test
	public void queuedPluginClipCannotCrossLoginsOrOutliveOptIn()
	{
		when(config.clipPlugins()).thenReturn(true);
		tick(1);
		List<Runnable> queued = new ArrayList<>();
		doAnswer(call -> queued.add(call.getArgument(0))).when(clientThread).invoke(any(Runnable.class));
		PluginMessage request = new PluginMessage("3d-recorder", "clip");
		plugin.onPluginMessage(request);
		state(GameState.LOGIN_SCREEN);
		when(client.getAccountHash()).thenReturn(43L);
		state(GameState.LOGGED_IN);
		tick(2);
		queued.get(0).run();
		tick(3);
		plugin.onPluginMessage(request);
		when(config.clipPlugins()).thenReturn(false);
		queued.get(1).run();
		tick(4);
		tick(9);
		assertEquals(0, file.size());
		assertTrue(plugin.panelState().clips.isEmpty());
	}

	@Test
	public void automaticUploadOfAPluginClipStillAsksWhenConfigured() throws IOException
	{
		when(config.clipPlugins()).thenReturn(true);
		when(config.clipShareEvery()).thenReturn(true);
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipShareAlwaysAsk()).thenReturn(true);
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(file.toByteArray()));
		tick(1);
		plugin.onPluginMessage(new PluginMessage("3d-recorder", "clip"));
		tick(2);
		tick(6);
		EmbertidePlugin.SavedFile saved = plugin.panelState().clips.get(0);
		assertEquals(ClipLinks.Kind.ASKING, plugin.linkState(saved.name).kind);
	}

	@Test
	public void uploadHotkeyWaitsForConfirmationOnAnAlreadySavedClip() throws IOException
	{
		plugin.clipThat();
		tick(1);
		tick(8);
		EmbertidePlugin.SavedFile clip = plugin.panelState().clips.get(0);
		when(folder.openInputStream()).thenReturn(new ByteArrayInputStream(file.toByteArray()));
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipShareAlwaysAsk()).thenReturn(true);
		plugin.clearRecentClips(List.of(clip));
		assertTrue(plugin.panelState().clips.isEmpty());
		plugin.shareLastClip();
		assertEquals(ClipLinks.Kind.ASKING, plugin.linkState(clip.name).kind);
		assertEquals(List.of(clip), plugin.panelState().clips);
		plugin.answerLink(clip.name, clip.title, null, false, false);
		assertEquals(ClipLinks.Kind.NONE, plugin.linkState(clip.name).kind);
	}

	@Test
	public void clipOnArrivalIncludesBothWorldsEvenOnTheSameTile() throws IOException
	{
		seconds = 1;
		when(client.getAccountHash()).thenReturn(-1L);
		state(GameState.HOPPING);
		assertFalse(plugin.panelState().canClip);
		plugin.clipThat();
		tick(1);
		state(GameState.LOADING);
		plugin.onActorDeath(new ActorDeath(player));
		tick(2);
		when(client.getWorld()).thenReturn(302);
		when(client.getAccountHash()).thenReturn(42L);
		state(GameState.LOGGED_IN);
		assertEquals(0, file.size());
		plugin.clipThat();
		tick(3);
		tick(8);
		List<JsonObject> rows = rows();
		assertEquals(1, count(rows, RowTypes.HEADER));
		assertEquals(301, rows.get(0).getAsJsonObject("world").get("world_number").getAsInt());
		assertEquals(2, rows.get(0).getAsJsonObject("clip").get("at_s").getAsDouble(), 0.001);
		assertEquals(2, count(rows, "osrs.scene_loaded"));
		assertEquals(1, count(rows, RowTypes.SCENE));
		JsonObject reset = payloads(rows, RowTypes.SCENE).get(0);
		assertTrue(reset.get("reset").getAsBoolean());
		assertEquals(302, reset.get("world_number").getAsInt());
		assertEquals(List.of(true, false), payloads(rows, "mccr.loading").stream()
			.map(payload -> payload.get("active").getAsBoolean()).collect(Collectors.toList()));
		assertEquals(2, count(rows, RowTypes.POSITION));
		assertEquals(0, count(rows, "player.death"));
		assertEquals(1, count(rows, "osrs.clip_mark"));
		assertEquals(1, count(rows, "mccr.capture_end"));
	}

	@Test
	public void deathAfterHopKeepsTheEarlierScene() throws IOException
	{
		state(GameState.HOPPING);
		state(GameState.LOGGED_IN);
		tick(2);
		plugin.onActorDeath(new ActorDeath(player));
		tick(3);
		tick(8);
		List<JsonObject> rows = rows();
		assertEquals("death", rows.get(0).getAsJsonObject("clip").get("reason").getAsString());
		assertEquals(2, count(rows, "osrs.scene_loaded"));
	}

	@Test
	public void repeatedHopsDoNotUseUpTheLookBackOrStartAFile() throws IOException
	{
		tick(20);
		tick(37);
		state(GameState.HOPPING);
		seconds = 44;
		state(GameState.LOGGED_IN);
		tick(44);
		state(GameState.HOPPING);
		seconds = 50;
		state(GameState.LOGGED_IN);
		tick(50);
		assertEquals(0, file.size());
		plugin.clipThat();
		tick(51);
		tick(55);
		List<JsonObject> rows = rows();
		assertEquals(3, count(rows, "osrs.scene_loaded"));
		assertEquals(2, count(rows, RowTypes.SCENE));
		assertEquals(33, rows.get(0).getAsJsonObject("clip").get("at_s").getAsDouble(), 0.001);
	}

	@Test
	public void triggerJustBeforeTheHopKeepsTheTimeAfterIt() throws IOException
	{
		seconds = 1;
		plugin.clipThat();
		state(GameState.HOPPING);
		tick(10);
		assertTrue(plugin.panelState().clips.isEmpty());
		state(GameState.LOGGED_IN);
		tick(11);
		tick(14);
		assertTrue(plugin.panelState().clips.isEmpty());
		tick(15);
		List<JsonObject> rows = rows();
		assertEquals(2, count(rows, "osrs.scene_loaded"));
		assertEquals(1, rows.get(0).getAsJsonObject("clip").get("at_s").getAsDouble(), 0.001);
	}

	@Test
	public void aClipAlreadyBeingSavedContinuesOnTheNewWorld() throws IOException
	{
		plugin.clipThat();
		tick(1);
		state(GameState.HOPPING);
		seconds = 8;
		state(GameState.LOGGED_IN);
		tick(9);
		assertTrue(plugin.panelState().clips.isEmpty());
		tick(12);
		List<JsonObject> rows = rows();
		assertEquals(2, count(rows, "osrs.scene_loaded"));
		assertEquals(1, count(rows, RowTypes.SCENE));
		assertEquals(1, count(rows, "mccr.capture_end"));
	}

	@Test
	public void aKeptClipStillHasAWallClockLimit() throws IOException
	{
		plugin.clipThat();
		tick(1);
		state(GameState.HOPPING);
		seconds = 130;
		state(GameState.LOGGED_IN);
		assertEquals(1, count(rows(), "osrs.scene_loaded"));
		assertEquals(ClipBuffers.MAX_CLIP_S, plugin.panelState().clips.get(0).seconds, 0.001);
		assertFalse(plugin.panelState().canClip);
	}

	private void assertFreshBufferOnLogin() throws IOException
	{
		state(GameState.LOGGED_IN);
		assertFalse(plugin.panelState().canClip);
		tick(2);
		plugin.clipThat();
		tick(3);
		tick(8);
		List<JsonObject> rows = rows();
		assertEquals(1, count(rows, "osrs.scene_loaded"));
		assertEquals(0, count(rows, RowTypes.SCENE));
		assertEquals(0, count(rows, "osrs.game_state"));
	}

	@Test
	public void anotherAccountStartsFresh() throws IOException
	{
		state(GameState.HOPPING);
		when(client.getAccountHash()).thenReturn(43L);
		assertFreshBufferOnLogin();
	}

	@Test
	public void unknownAccountStartsFresh() throws IOException
	{
		state(GameState.HOPPING);
		when(client.getAccountHash()).thenReturn(-1L);
		assertFreshBufferOnLogin();
	}

	@Test
	public void turningOffClipsDuringTheHopDropsTheBuffer() throws IOException
	{
		state(GameState.HOPPING);
		when(config.clipDeaths()).thenReturn(false);
		tick(1);
		when(config.clipDeaths()).thenReturn(true);
		assertFreshBufferOnLogin();
	}

	@Test
	public void logoutDuringHopEndsTheBuffer() throws IOException
	{
		state(GameState.HOPPING);
		state(GameState.LOGIN_SCREEN);
		assertFreshBufferOnLogin();
	}

	@Test
	public void lostConnectionEndsTheBuffer() throws IOException
	{
		state(GameState.CONNECTION_LOST);
		assertFreshBufferOnLogin();
	}

	@Test
	public void recordingAndClipReceiveEachEventOnceWhenTheirSceneIsReady() throws IOException
	{
		when(config.recordGameSounds()).thenReturn(true);
		ByteArrayOutputStream recording = new ByteArrayOutputStream();
		when(folder.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenReturn(recording, file);
		plugin.startRecording();
		tick(1);
		SoundEffectPlayed sound = new SoundEffectPlayed(player);
		sound.setSoundId(10);
		plugin.onSoundEffectPlayed(sound);
		state(GameState.LOADING);
		// Stats still arrive during a scene change. Sounds need the new scene.
		plugin.onStatChanged(new StatChanged(Skill.FISHING, 100, 2, 2));
		sound.setSoundId(20);
		plugin.onSoundEffectPlayed(sound);
		state(GameState.LOGGED_IN);
		tick(2);
		sound.setSoundId(30);
		plugin.onSoundEffectPlayed(sound);
		plugin.clipThat();
		tick(3);
		tick(7);
		plugin.stopRecording();
		for (List<JsonObject> result : List.of(rows(recording), rows()))
		{
			assertEquals(1, count(result, "osrs.stat"));
			assertEquals(List.of(10, 30), payloads(result, "osrs.sound").stream()
				.map(payload -> payload.get("sound").getAsInt()).collect(Collectors.toList()));
		}
	}

	@Test
	public void gameEffectsCanBeDisabledAndNeverEchoFromTheViewer() throws Exception
	{
		assertTrue(mock(EmbertideConfig.class, org.mockito.Mockito.CALLS_REAL_METHODS).recordGameSounds());
		gg.embertide.runelite.viewer.Viewer viewer = mock(gg.embertide.runelite.viewer.Viewer.class);
		set("viewer", viewer);
		SoundEffectPlayed sound = new SoundEffectPlayed(player);
		sound.setSoundId(5);
		plugin.onSoundEffectPlayed(sound);
		when(config.recordGameSounds()).thenReturn(true);
		when(viewer.playingEffect()).thenReturn(true);
		plugin.onSoundEffectPlayed(sound);
		plugin.clipThat();
		tick(1);
		tick(5);
		assertEquals(0, count(rows(), "osrs.sound"));
	}

	@Test
	public void aMicCheckNeverReachesTheRollingBufferOrFullRecording() throws Exception
	{
		ByteArrayOutputStream recording = new ByteArrayOutputStream();
		when(folder.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenReturn(recording, file);
		TargetDataLine input = mock(TargetDataLine.class);
		CountDownLatch captured = new CountDownLatch(1);
		when(input.isOpen()).thenReturn(true);
		when(input.available()).thenReturn(Microphone.BYTES).thenAnswer(call -> {
			captured.countDown();
			return 0;
		});
		when(input.read(any(byte[].class), eq(0), eq(Microphone.BYTES))).thenReturn(Microphone.BYTES);
		Microphone mic = new Microphone(plugin.nanos, () -> input);
		set("microphone", mic);
		try
		{
			plugin.startRecording();
			tick(1);
			tick(2);
			plugin.testMicrophone();
			assertTrue(captured.await(2, TimeUnit.SECONDS));
			plugin.onClientTick(new ClientTick());
			tick(3);
			plugin.clipThat();
			plugin.stopRecording();
			assertTrue(mic.listening());
			assertTrue(plugin.microphoneCheck().active());
			plugin.cancelMicTest();
			verify(input, timeout(2000)).close();
			tick(4);
			tick(8);
			assertTrue(payloads(rows(recording), RowTypes.MICROPHONE).isEmpty());
			assertTrue(payloads(rows(), RowTypes.MICROPHONE).isEmpty());
			assertFalse(plugin.panelState().saved.get(0).hasMicrophone);
			assertFalse(plugin.panelState().clips.get(0).hasMicrophone);
			assertFalse(plugin.panelState().microphoneEnabled);
		}
		finally { plugin.cancelMicTest(); }
	}

	@org.junit.Rule public final org.junit.rules.TemporaryFolder audioFolder = new org.junit.rules.TemporaryFolder();

	private void readVoiceFile(EmbertidePlugin.SavedFile saved, ByteArrayOutputStream target) throws IOException
	{
		assertTrue(saved.name.startsWith("mic-osrs-"));
		try (var input = saved.path.openInputStream())
		{
			input.transferTo(target);
		}
	}

	@Test
	public void oneInputKeepsDistinctTimesInLocalClipAndFullRecording() throws Exception
	{
		set("folder", Filepath.Unchecked.getRooted(audioFolder.getRoot().toPath()));
		ByteArrayOutputStream recording = new ByteArrayOutputStream();
		TargetDataLine input = mock(TargetDataLine.class);
		CountDownLatch captured = new CountDownLatch(1);
		when(input.isOpen()).thenReturn(true);
		when(input.available()).thenReturn(Microphone.BYTES).thenAnswer(call -> {
			captured.countDown();
			return 0;
		});
		when(input.read(any(byte[].class), eq(0), eq(Microphone.BYTES))).thenAnswer(call -> {
			call.getArgument(0, byte[].class)[0] = 42;
			return Microphone.BYTES;
		});
		Microphone mic = new Microphone(plugin.nanos, () -> input);
		set("microphone", mic);
		try
		{
			plugin.startRecording();
			tick(1);
			tick(2);
			when(config.recordMicrophone()).thenReturn(true);
			when(config.recordGameSounds()).thenReturn(true);
			plugin.onClientTick(new ClientTick());
			assertTrue(captured.await(2, TimeUnit.SECONDS));
			SoundEffectPlayed sound = new SoundEffectPlayed(player);
			sound.setSoundId(10);
			plugin.onSoundEffectPlayed(sound);
			tick(3);
			plugin.clipThat();
			plugin.stopRecording();
			assertTrue(plugin.panelState().text.contains("Microphone on for clips"));
			when(config.recordMicrophone()).thenReturn(false);
			plugin.onClientTick(new ClientTick());
			verify(input, timeout(2000)).close();
			tick(4);
			tick(8);
			readVoiceFile(plugin.panelState().saved.get(0), recording);
			readVoiceFile(plugin.panelState().clips.get(0), file);
			List<JsonObject> sessionAudio = payloads(rows(recording), RowTypes.MICROPHONE);
			List<JsonObject> clipAudio = payloads(rows(), RowTypes.MICROPHONE);
			assertEquals(1, sessionAudio.size());
			assertEquals(1, clipAudio.size());
			assertTrue(plugin.panelState().saved.get(0).hasMicrophone);
			assertTrue(plugin.panelState().clips.get(0).hasMicrophone);
			for (List<JsonObject> recordingRows : List.of(rows(recording), rows()))
			{
				JsonObject effect = recordingRows.stream().filter(row -> row.get("type").getAsString().equals("osrs.sound"))
					.findFirst().orElseThrow();
				double start = payloads(recordingRows, RowTypes.MICROPHONE).get(0).get("start_s").getAsDouble();
				assertEquals(start + .1, effect.get("elapsed_s").getAsDouble(), .00001);
			}
			assertEquals(.9, sessionAudio.get(0).get("start_s").getAsDouble(), .00001);
			assertEquals(1.9, clipAudio.get(0).get("start_s").getAsDouble(), .00001);
			assertEquals(sessionAudio.get(0).get("pcm16le"), clipAudio.get(0).get("pcm16le"));
			assertEquals(42, Base64.getDecoder().decode(clipAudio.get(0).get("pcm16le").getAsString())[0]);
		}
		finally { mic.enable(false); }
	}

	@Test
	public void aFullRecordingStillStartsANewPart()
	{
		plugin.startRecording();
		tick(1);
		assertTrue(plugin.panelState().recording);
		state(GameState.HOPPING);
		assertEquals(1, plugin.panelState().saved.size());
		state(GameState.LOGGED_IN);
		tick(2);
		assertTrue(plugin.panelState().recording);
		plugin.stopRecording();
		assertEquals(2, plugin.panelState().saved.size());
		assertTrue(plugin.panelState().canClip);
	}

	private void checkWindow(ByteArrayOutputStream bytes, double before, double duration) throws IOException
	{
		List<JsonObject> saved = rows(bytes);
		assertEquals(before, saved.get(0).getAsJsonObject("clip").get("at_s").getAsDouble(), 0.001);
		assertEquals(duration, saved.get(saved.size() - 1).get("elapsed_s").getAsDouble(), 0.001);
		assertEquals(1, count(saved, "mccr.capture_start"));
		assertEquals(1, count(saved, "mccr.capture_end"));
		assertEquals(0, saved.stream().filter(r -> RowTypes.POSITION.equals(r.get("type").getAsString()))
			.findFirst().orElseThrow().get("elapsed_s").getAsDouble(), 0.001);
		gg.embertide.runelite.viewer.ClipReadback.check(bytes.toByteArray(), duration);
	}

	@Test
	public void automaticAndManualClipsCutAtTheRequestedLeadIn() throws Exception
	{
		ByteArrayOutputStream second = new ByteArrayOutputStream();
		when(folder.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenReturn(file, second);
		for (int at = 1; at <= 35; at++) tick(at);
		plugin.onActorDeath(new ActorDeath(player));
		tick(36);
		tick(40);
		checkWindow(file, 20, 25);
		// Saving the previous clip must not consume the lead-in to this one.
		tick(41);
		plugin.clipThat();
		tick(42);
		tick(46);
		checkWindow(second, 20, 25);
	}

	@Test
	public void overlappingHydraTriggersExtendOnlyTheTail() throws Exception
	{
		for (int at = 1; at <= 33; at++) tick(at);
		plugin.onActorDeath(new ActorDeath(player));
		tick(34);
		tick(36);
		plugin.clipThat();
		tick(37);
		tick(38);
		assertTrue(plugin.panelState().clips.isEmpty());
		tick(41);
		checkWindow(file, 20, 28);
		assertEquals("death", rows().get(0).getAsJsonObject("clip").get("reason").getAsString());
		assertEquals(1, count(rows(), "osrs.clip_mark"));
	}

	@Test
	public void manualOnlyTwoMinuteSaveAfterEnablingAndHopping() throws Exception
	{
		when(config.clipDeaths()).thenReturn(false);
		tick(1);
		assertFalse(plugin.panelState().canClip);
		when(config.clipManual()).thenReturn(true);
		when(config.clipBefore()).thenReturn(120);
		for (int at = 2; at <= 80; at++) tick(at);
		assertEquals(78, plugin.panelState().clipHistory);
		state(GameState.HOPPING);
		seconds = 86;
		state(GameState.LOGGED_IN);
		for (int at = 86; at <= 140; at++) tick(at);
		assertEquals(120, plugin.panelState().clipHistory);
		plugin.clipThat();
		tick(145);
		checkWindow(file, 126, 131);
	}

	@Test
	public void activeOverheadIsCapturedAgainAfterChangingWorlds() throws Exception
	{
		when(player.getOverheadIcon()).thenReturn(net.runelite.api.HeadIcon.MAGIC);
		tick(1);
		state(GameState.HOPPING);
		seconds = 3;
		when(client.getWorld()).thenReturn(302);
		state(GameState.LOGGED_IN);
		tick(4);
		plugin.clipThat();
		tick(9);
		List<JsonObject> changes = payloads(rows(), RowTypes.HEAD_ICONS);
		assertEquals(2, changes.stream()
			.filter(p -> p.getAsJsonArray("icons").get(0).getAsJsonArray().get(1).getAsInt() == 2).count());
	}

	@Test
	public void tenMinutesBeforeHotkeyWithFullTailAndNoBackgroundFile() throws Exception
	{
		when(config.clipBefore()).thenReturn(600);
		for (int at = 1; at <= 605; at++) { tick(at); }
		assertEquals(0, file.size());
		Field key = EmbertidePlugin.class.getDeclaredField("clipKey");
		key.setAccessible(true);
		((HotkeyListener) key.get(plugin)).hotkeyPressed();
		tick(609);
		assertEquals(0, file.size());
		tick(610);
		checkWindow(file, 600, 605);
		assertEquals(1, count(rows(), "osrs.clip_mark"));
	}

	@Test
	public void warmupAndOverlappingRequestsDoNotConsumeTheRollingHistory() throws Exception
	{
		ByteArrayOutputStream second = new ByteArrayOutputStream();
		when(folder.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenReturn(file, second);
		when(config.clipBefore()).thenReturn(60);
		tick(1);
		tick(7);
		assertEquals(7, plugin.panelState().clipAvailable);
		plugin.clipThat();
		tick(10);
		plugin.clipThat();
		tick(15);
		checkWindow(file, 7, 15);
		for (int at = 16; at <= 121; at++) { tick(at); }
		plugin.clipThat();
		tick(126);
		checkWindow(second, 60, 65);
		assertEquals(1, count(rows(second), "osrs.clip_mark"));
		assertEquals(2, plugin.panelState().clips.size());
	}

	@Test
	public void longWindowCountsPlayAcrossHopsAndForgetsThePreviousAccount() throws Exception
	{
		when(config.clipBefore()).thenReturn(60);
		for (int at = 1; at <= 42; at++) { tick(at); }
		state(GameState.HOPPING);
		seconds = 52;
		when(client.getWorld()).thenReturn(302);
		state(GameState.LOGGED_IN);
		for (int at = 52; at <= 80; at++) { tick(at); }
		plugin.clipThat();
		tick(85);
		checkWindow(file, 70, 75);
		assertTrue(count(rows(), RowTypes.SCENE) >= 1);
		state(GameState.HOPPING);
		when(client.getAccountHash()).thenReturn(43L);
		state(GameState.LOGGED_IN);
		tick(86);
		assertEquals(0, plugin.panelState().clipAvailable);
	}

	@Test
	public void aClipStartingAfterAHopOpensInTheNewWorld() throws Exception
	{
		when(config.clipBefore()).thenReturn(60);
		tick(1);
		tick(3);
		state(GameState.HOPPING);
		seconds = 7;
		when(client.getWorld()).thenReturn(302);
		state(GameState.LOGGED_IN);
		for (int at = 7; at <= 80; at++) { tick(at); }
		plugin.clipThat();
		tick(85);
		checkWindow(file, 60, 65);
		List<JsonObject> saved = rows();
		assertEquals(302, saved.get(0).getAsJsonObject("world").get("world_number").getAsInt());
		assertTrue(saved.stream().noneMatch(r -> RowTypes.SCENE.equals(r.get("type").getAsString())
			&& r.get("elapsed_s").getAsDouble() == 0));
	}

	@Test
	public void aLongClipCutAfterOptOutOmitsAllEarlierInterfaceStateButKeepsClicks() throws Exception
	{
		clipAfterOptOut(8);
	}

	@Test
	public void aLongClipCutExactlyAtOptOutOmitsAllEarlierInterfaceState() throws Exception
	{
		clipAfterOptOut(14);
	}

	private void clipAfterOptOut(int offAt) throws Exception
	{
		when(config.clipBefore()).thenReturn(46);
		when(config.recordInterface()).thenReturn(true);
		when(config.recordClicks()).thenReturn(true);
		when(client.getTopLevelInterfaceId()).thenReturn(548);
		tick(1);
		when(config.recordInterface()).thenReturn(false);
		// A non-interface row at the cut can arrive before the close at the same time.
		seconds = offAt;
		plugin.onMenuOptionClicked(new MenuOptionClicked(mock(MenuEntry.class)));
		tick(offAt);
		tick(60);
		plugin.onMenuOptionClicked(new MenuOptionClicked(mock(MenuEntry.class)));
		plugin.clipThat();
		tick(65);
		checkWindow(file, 46, 51);
		var saved = rows();
		for (String type : List.of(InterfaceRows.INVENTORY, InterfaceRows.EQUIPMENT, InterfaceRows.PRAYERS,
			InterfaceRows.SPELLBOOK, InterfaceRows.LAYOUT, WidgetRows.TYPE))
		{
			assertEquals(type, 0, count(saved, type));
		}
		assertEquals(offAt == 14 ? 2 : 1, count(saved, "osrs.click"));
	}

	@Test
	public void optingOutAtACheckpointEndsTheInterfaceOfThePreviousMinute() throws Exception
	{
		when(config.clipBefore()).thenReturn(60);
		when(config.recordInterface()).thenReturn(true);
		when(client.getTopLevelInterfaceId()).thenReturn(548);
		// Start a fresh minute with interface recording enabled at login.
		state(GameState.LOGIN_SCREEN);
		state(GameState.LOGGED_IN);
		tick(1);
		tick(60);
		when(config.recordInterface()).thenReturn(false);
		tick(61);
		tick(68);
		plugin.clipThat();
		tick(73);
		checkWindow(file, 60, 65);
		var saved = rows();
		var layout = payloads(saved, InterfaceRows.LAYOUT);
		assertEquals(2, layout.size());
		assertTrue(layout.get(1).get("closed").getAsBoolean());
		var widgets = payloads(saved, WidgetRows.TYPE);
		assertEquals(3, widgets.size());
		assertTrue(widgets.get(2).get("closed").getAsBoolean());
	}

	@Test
	public void longClipSpanningAHopClosesThePreviousLayout() throws Exception
	{
		when(config.clipBefore()).thenReturn(60);
		when(config.recordInterface()).thenReturn(true);
		when(client.getTopLevelInterfaceId()).thenReturn(548);
		tick(1);
		tick(3);
		state(GameState.HOPPING);
		seconds = 7;
		when(client.getTopLevelInterfaceId()).thenReturn(161);
		when(client.isResized()).thenReturn(true);
		state(GameState.LOGGED_IN);
		tick(7);
		plugin.clipThat();
		tick(12);
		var groups = payloads(rows(), WidgetRows.TYPE).stream().filter(row -> row.has("group")).collect(Collectors.toList());
		assertEquals(3, groups.size());
		assertEquals(548, groups.get(1).get("group").getAsInt());
		assertTrue(groups.get(1).get("closed").getAsBoolean());
		assertEquals(161, groups.get(2).get("group").getAsInt());
		assertTrue(groups.get(2).get("whole").getAsBoolean());
	}

	@Test
	public void longClipAfterAHopKeepsTheInterfaceAndLaterClicks() throws Exception
	{
		var saved = clipAfterInterfaceHop(true);
		for (String type : List.of(InterfaceRows.INVENTORY, InterfaceRows.EQUIPMENT, InterfaceRows.PRAYERS,
			InterfaceRows.SPELLBOOK, InterfaceRows.LAYOUT))
		{
			assertEquals(type, 1, count(saved, type));
		}
		assertEquals("[995,42]", payloads(saved, InterfaceRows.INVENTORY).get(0).getAsJsonArray("items").get(0).toString());
		var widgets = payloads(saved, WidgetRows.TYPE);
		assertEquals(2, widgets.size());
		assertEquals("[765,503]", widgets.get(0).get("canvas").toString());
		assertTrue(widgets.get(1).get("whole").getAsBoolean());
		var component = widgets.get(1).getAsJsonArray("c").get(0).getAsJsonObject();
		assertTrue(component.has("type"));
		assertEquals(25, component.getAsJsonArray("at").get(0).getAsInt());
	}

	@Test
	public void longClipAfterAHopLeavesOutAnInterfaceSwitchedOffBeforeTheHop() throws Exception
	{
		var saved = clipAfterInterfaceHop(false);
		assertEquals(0, count(saved, InterfaceRows.INVENTORY));
		assertEquals(0, count(saved, WidgetRows.TYPE));
	}

	private List<JsonObject> clipAfterInterfaceHop(boolean keepInterface) throws Exception
	{
		when(config.clipBefore()).thenReturn(46);
		when(config.recordInterface()).thenReturn(true);
		when(config.recordClicks()).thenReturn(true);
		ItemContainer bag = mock(ItemContainer.class);
		when(bag.getItems()).thenReturn(new Item[]{new Item(995, 42)});
		when(client.getItemContainer(InventoryID.INV)).thenReturn(bag);
		when(client.getCanvasWidth()).thenReturn(765);
		when(client.getCanvasHeight()).thenReturn(503);
		when(client.getTopLevelInterfaceId()).thenReturn(548);
		Widget panel = mock(Widget.class);
		when(client.getWidget(548, 0)).thenReturn(panel);
		// Start a fresh minute with interface recording enabled at login.
		state(GameState.LOGIN_SCREEN);
		state(GameState.LOGGED_IN);
		tick(1);
		tick(3);
		when(config.recordInterface()).thenReturn(keepInterface);
		state(GameState.HOPPING);
		seconds = 7;
		when(client.getWorld()).thenReturn(302);
		state(GameState.LOGGED_IN);
		tick(7);
		MenuOptionClicked click = new MenuOptionClicked(mock(MenuEntry.class));
		plugin.onMenuOptionClicked(click);
		plugin.onChatMessage(new ChatMessage(null, ChatMessageType.GAMEMESSAGE, "", "Before clip", "", 0));
		if (keepInterface) when(panel.getRelativeX()).thenReturn(25);
		tick(8);
		// The cut at second 14 needs the post-hop baseline and the component change at second 8.
		tick(60);
		plugin.onMenuOptionClicked(click);
		plugin.clipThat();
		tick(65);
		checkWindow(file, 46, 51);
		List<JsonObject> saved = rows();
		assertEquals(0, count(saved, RowTypes.SCENE));
		assertEquals(0, count(saved, InterfaceRows.CHATBOX));
		assertEquals(1, count(saved, "osrs.click"));
		return saved;
	}

	@Test
	public void rollingAudioIsCutAtTheClipStartButNotAtTheNextCheckpoint() throws Exception
	{
		set("folder", Filepath.Unchecked.getRooted(audioFolder.getRoot().toPath()));
		when(config.clipBefore()).thenReturn(60);
		when(config.recordMicrophone()).thenReturn(true);
		Field field = EmbertidePlugin.class.getDeclaredField("clips");
		field.setAccessible(true);
		ClipBuffers buffers = (ClipBuffers) field.get(plugin);
		tick(1);
		tick(10);
		byte[] pcm = new byte[Microphone.BYTES];
		buffers.each(c -> c.microphone(new Microphone.Block(9_950_000_000L, pcm)));
		tick(61);
		buffers.each(c -> c.microphone(new Microphone.Block(60_950_000_000L, pcm)));
		tick(70);
		plugin.clipThat();
		tick(75);
		readVoiceFile(plugin.panelState().clips.get(0), file);
		checkWindow(file, 60, 65);
		List<JsonObject> audio = payloads(rows(), RowTypes.MICROPHONE);
		assertEquals(2, audio.size());
		assertEquals(0, audio.get(0).get("start_s").getAsDouble(), 0.001);
		assertEquals(pcm.length / 2, Base64.getDecoder().decode(audio.get(0).get("pcm16le").getAsString()).length);
		assertEquals(50.95, audio.get(1).get("start_s").getAsDouble(), 0.001);
		assertEquals(pcm.length, Base64.getDecoder().decode(audio.get(1).get("pcm16le").getAsString()).length);
	}

	@Test
	public void crowdedHistoryEvictsOldestCompleteMinutesAndKeepsTheTail() throws Exception
	{
		// A large motion budget should shorten history, leaving a self-contained playable file.
		List<ClipHistory> parts = new ArrayList<>();
		List<ClipBuffers.Saved> result = new ArrayList<>();
		LongClips rolling = new LongClips(gson, Runnable::run, Runnable::run, (recorder, names) ->
		{
			parts.add((ClipHistory) recorder);
			OsrsCapture capture = new OsrsCapture(client, recorder, config, "osrs:surface", "local", 301,
				"test", 1, names, 120);
			capture.session().clock(plugin.nanos, java.time.Instant::now);
			capture.start();
			return capture;
		}, tag -> new MccrFileRecorder(gson, folder, () -> "test", Runnable::run), row -> {},
			(trigger, target, saved) -> result.add(saved), new ArrayList<>());
		for (int at = 0; at <= 180; at++)
		{
			seconds = at;
			rolling.tick(plugin.nanos.getAsLong(), 5, 600);
			if (at % 60 == 0) { parts.get(parts.size() - 1).samples = 100_000; }
		}
		seconds = 190;
		rolling.tick(plugin.nanos.getAsLong(), 5, 600);
		assertEquals(70, rolling.available());
		assertEquals(0, file.size());
		rolling.queue(new ClipTriggers.Trigger("clip_key", "Save"), plugin.nanos.getAsLong(), 600, 5);
		seconds = 195;
		rolling.tick(plugin.nanos.getAsLong(), 5, 600);
		assertEquals(75, result.get(0).seconds, 0.01);
		checkWindow(file, 70, 75);
	}
}
