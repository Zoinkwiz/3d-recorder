package gg.embertide.runelite.viewer;

import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.swing.JComboBox;
import javax.swing.JSlider;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.events.GameStateChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Filepath;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(MockitoJUnitRunner.class)
public class ViewerTest
{
	@Mock private Client client;
	@Mock private ClientThread clientThread;
	@Mock private OverlayManager overlays;
	@Mock private MouseManager mouse;
	@Mock private Filepath folder;
	@InjectMocks private Viewer viewer;
	private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
	private FloatingOverlay window;

	@Before
	public void start() throws Exception
	{
		doAnswer(invocation -> {
			tasks.add(invocation.getArgument(0));
			return null;
		}).when(clientThread).invokeLater(any(Runnable.class));
		viewer.startUp();
		next();
		ArgumentCaptor<FloatingOverlay> captured = ArgumentCaptor.forClass(FloatingOverlay.class);
		verify(overlays).add(captured.capture());
		window = captured.getValue();
		verify(mouse).registerMouseListener(window);
		verify(mouse).registerMouseWheelListener(window);
	}

	private void next() throws Exception
	{
		Runnable task = tasks.poll(5, TimeUnit.SECONDS);
		assertNotNull("Client callback", task);
		task.run();
	}

	private void watch(GameState state) throws Exception
	{
		when(client.getGameState()).thenReturn(state);
		when(client.getCanvasWidth()).thenReturn(765);
		when(client.getCanvasHeight()).thenReturn(503);
		viewer.folder(folder);
		when(folder.joinSegment("clip.e4d")).thenReturn(folder);
		when(folder.isFile()).thenReturn(true);
		String data = "{\"type\":\"mccr.header\",\"format\":\"mccr/0.1\",\"game\":\"osrs\"}\n"
			+ "{\"type\":\"player.position\",\"payload\":{\"osrs\":{\"world_x\":3200,\"world_y\":3200}}}\n"
			+ "{\"type\":\"osrs.appearance\",\"payload\":{\"transformed_npc_id\":7}}\n"
			+ "{\"type\":\"mccr.capture_end\",\"elapsed_s\":180}\n";
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
		load();
	}

	private void load() throws Exception
	{
		viewer.load("clip.e4d");
		next();
		next();
	}

	private boolean visible()
	{
		Graphics2D g = new BufferedImage(765, 503, BufferedImage.TYPE_INT_RGB).createGraphics();
		try
		{
			return window.render(g) != null;
		}
		finally
		{
			g.dispose();
		}
	}

	@Test
	public void partyPlaybackKeepsTheLocalCameraAndYieldsToLocalInput() throws Exception
	{
		watch(GameState.LOGGED_IN);
		String data = "{\"type\":\"mccr.header\",\"format\":\"mccr/0.1\",\"game\":\"osrs\"}\n"
			+ "{\"type\":\"osrs.poses\",\"payload\":{\"poses\":[[\"player\",10,10,0,0,0,-1,-1,0,0,7]]}}\n"
			+ "{\"type\":\"mccr.capture_end\",\"elapsed_s\":30}\n";
		PartyClip clip = new PartyClip(data.getBytes(StandardCharsets.UTF_8));
		long selection = viewer.selection();
		assertTrue(viewer.openParty(clip, selection, true));
		assertFalse(viewer.playing());
		assertTrue(visible());
		ReplayCamera camera = window.camera();
		long controls = viewer.controls();
		viewer.follow(clip, 12.5, .5, false, false);
		assertEquals(12.5, viewer.seconds(), 0);
		assertEquals(.5, viewer.speed(), 0);
		assertFalse(viewer.looping());
		viewer.follow(clip, 32, 2, true, true);
		assertEquals(2, viewer.seconds(), .01);
		assertTrue(viewer.playing());
		assertSame(camera, window.camera());
		assertEquals(controls, viewer.controls());
		viewer.scrub(9);
		next();
		assertTrue(viewer.controls() > controls);
		assertFalse(viewer.playing());
		assertFalse(viewer.openParty(clip, selection, true));
		assertEquals(9, viewer.seconds(), 0);
		load();
		assertFalse(viewer.showing(clip));
		viewer.follow(clip, 15, 4, false, true);
		assertTrue(viewer.playing());
	}

	@Test
	public void watchOpensOutsideTheHouseAndCanSwitchBackAndForth() throws Exception
	{
		watch(GameState.LOGGED_IN);
		assertTrue(visible());
		viewer.houseMode(true);
		next();
		assertFalse(visible());
		viewer.placeHere();
		next();
		assertFalse(visible());
		viewer.houseMode(false);
		next();
		assertTrue(visible());
		viewer.houseMode(true);
		next();
		load();
		assertTrue(visible());
		verify(client, never()).registerRuneLiteObject(any());
		verify(client, never()).getDrawCallbacks();
	}

	@Test
	public void onlyHouseModePlacesObjectsAndSwitchingBackRemovesThem() throws Exception
	{
		WorldView house = mock(WorldView.class);
		when(house.isInstance()).thenReturn(true);
		when(house.getInstanceTemplateChunks()).thenReturn(new int[][][]{{{54320000}}});
		when(client.getTopLevelWorldView()).thenReturn(house);
		Player player = mock(Player.class);
		when(client.getLocalPlayer()).thenReturn(player);
		LocalPoint anchor = new LocalPoint(4096, 4096, house);
		when(player.getLocalLocation()).thenReturn(anchor);
		IndexDataBase config = mock(IndexDataBase.class);
		ModelData data = mock(ModelData.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.NPC, 7)).thenReturn(new byte[]{1, 1, 0, 9, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		Model model = FloatingSceneTest.triangle();
		when(data.light(64, 850, -30, -50, -30)).thenReturn(model);
		watch(GameState.LOGGED_IN);
		verify(client, never()).registerRuneLiteObject(any());
		viewer.houseMode(true);
		next();
		viewer.hideSurroundings(false);
		next();
		viewer.placeHere();
		next();
		ArgumentCaptor<ReplayObject> placed = ArgumentCaptor.forClass(ReplayObject.class);
		verify(client).registerRuneLiteObject(placed.capture());
		assertFalse(visible());
		viewer.houseMode(false);
		next();
		verify(client).removeRuneLiteObject(placed.getValue());
		assertTrue(visible());
	}

	@Test
	public void watchTabDefaultsToTheWindowAndKeepsThePlayheadAcrossViews() throws Exception
	{
		WatchPanel[] panel = new WatchPanel[1];
		SwingUtilities.invokeAndWait(() -> panel[0] = (WatchPanel) viewer.panel());
		next();
		watch(GameState.LOGGED_IN);
		viewer.scrub(90);
		next();
		SwingUtilities.invokeAndWait(() ->
		{
			JComboBox<?> mode = component(panel[0], JComboBox.class);
			assertEquals("Floating window", mode.getSelectedItem());
			assertEquals(5000, component(panel[0], JSlider.class).getValue());
			mode.setSelectedIndex(1);
		});
		next();
		assertFalse(visible());
		SwingUtilities.invokeAndWait(() ->
		{
			JComboBox<?> mode = component(panel[0], JComboBox.class);
			assertEquals("In my house", mode.getSelectedItem());
			assertEquals(5000, component(panel[0], JSlider.class).getValue());
			mode.setSelectedIndex(0);
		});
		next();
		assertTrue(visible());
		SwingUtilities.invokeAndWait(() -> assertEquals(5000, component(panel[0], JSlider.class).getValue()));
	}

	private static <T> T component(WatchPanel panel, Class<T> type)
	{
		for (Component child : panel.getComponents())
		{
			if (type.isInstance(child))
			{
				return type.cast(child);
			}
		}
		throw new AssertionError(type);
	}

	@Test
	public void closingAndReopeningDoesNotRereadTheFile() throws Exception
	{
		watch(GameState.LOGGED_IN);
		viewer.clear();
		next();
		assertFalse(visible());
		viewer.showWindow();
		next();
		assertTrue(visible());
		verify(folder).openInputStream();
	}

	@Test
	public void loginStartsPendingReplayAndOnlyLogoutClosesIt() throws Exception
	{
		watch(GameState.LOGIN_SCREEN);
		assertFalse(visible());
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		viewer.onClientTick(null);
		assertTrue(visible());
		GameStateChanged change = new GameStateChanged();
		change.setGameState(GameState.LOADING);
		viewer.onGameStateChanged(change);
		assertTrue(visible());
		change.setGameState(GameState.LOGIN_SCREEN);
		viewer.onGameStateChanged(change);
		assertFalse(visible());
	}

	@After
	public void stop() throws Exception
	{
		viewer.shutDown();
		next();
		assertFalse(visible());
		verify(mouse).unregisterMouseListener(window);
		verify(mouse).unregisterMouseWheelListener(window);
		verify(overlays).remove(window);
	}
}
