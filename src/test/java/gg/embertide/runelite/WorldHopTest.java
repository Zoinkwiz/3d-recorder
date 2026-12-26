package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Player;
import net.runelite.api.Skill;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.SoundEffectPlayed;
import net.runelite.api.events.StatChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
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
			return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
				.map(line -> gson.fromJson(line, JsonObject.class)).collect(Collectors.toList());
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
		plugin.shareLastClip();
		assertEquals(ClipLinks.Kind.ASKING, plugin.linkState(clip.name).kind);
		plugin.answerLink(clip.name, clip.title, null, false);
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
		tick(20); // Both rolling captures now have a scene.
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
		assertEquals(50, rows.get(0).getAsJsonObject("clip").get("at_s").getAsDouble(), 0.001);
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
}
