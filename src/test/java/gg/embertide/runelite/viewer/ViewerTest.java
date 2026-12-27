package gg.embertide.runelite.viewer;

import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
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
		viewer.scrub(4);
		viewer.scrub(5);
		viewer.scrub(9);
		next();
		next();
		assertEquals(controls, viewer.controls());
		next();
		assertEquals(controls + 1, viewer.controls());
		assertFalse(viewer.playing());
		assertFalse(viewer.openParty(clip, selection, true));
		assertEquals(9, viewer.seconds(), 0);
		load();
		assertFalse(viewer.showing(clip));
		viewer.follow(clip, 15, 4, false, true);
		assertTrue(viewer.playing());
	}

	@Test
	public void watchPlaysInTheWindowAndAddsNothingToTheGame() throws Exception
	{
		watch(GameState.LOGGED_IN);
		assertTrue(visible());
		load();
		assertTrue(visible());
		verify(client, never()).registerRuneLiteObject(any());
		verify(client, never()).getDrawCallbacks();
	}

	private WatchPanel watchPanel() throws Exception
	{
		WatchPanel[] panel = new WatchPanel[1];
		SwingUtilities.invokeAndWait(() -> panel[0] = (WatchPanel) viewer.panel());
		next();
		return panel[0];
	}

	@Test
	public void watchTabHidesThePlayerUntilLoadAndKeepsNoticesVisible() throws Exception
	{
		WatchPanel panel = watchPanel();
		SwingUtilities.invokeAndWait(() -> {
			assertEquals(1, controls(panel).count());
			assertTrue(button(panel, "Open recording…").isEnabled());
		});
		viewer.folder(null);
		viewer.load("clip.e4d");
		next();
		SwingUtilities.invokeAndWait(() -> {
			assertTrue(controls(panel).noneMatch(JSlider.class::isInstance));
			assertTrue(component(panel, JTextArea.class).getText().contains("folder is not ready"));
		});
	}

	@Test
	public void watchTabShowsTheClipTitleAndExpandsCameraHelpOnDemand() throws Exception
	{
		WatchPanel panel = watchPanel();
		watch(GameState.LOGIN_SCREEN);
		SwingUtilities.invokeAndWait(() -> {
			assertEquals("clip.e4d", component(panel, JLabel.class).getText());
			assertFalse(button(panel, "Play").isEnabled());
			assertTrue(component(panel, JTextArea.class).getText().contains("Log in"));
		});
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		viewer.load("clip.e4d", "Fletching level 96");
		next();
		SwingUtilities.invokeAndWait(() -> {
			assertFalse(component(panel, JSlider.class).isEnabled());
			assertTrue(component(panel, JTextArea.class).getText().contains("Reading recording"));
		});
		next();
		SwingUtilities.invokeAndWait(() -> {
			JLabel title = component(panel, JLabel.class);
			assertEquals("Fletching level 96", title.getText());
			assertEquals("clip.e4d", title.getToolTipText());
			assertTrue(button(panel, "Pause").isEnabled());
			JButton camera = button(panel, "Camera controls");
			assertEquals(1, controls(panel).filter(JTextArea.class::isInstance).count());
			camera.doClick(0);
			assertTrue(component(panel, JTextArea.class).getText().contains("orbit"));
			camera.doClick(0);
			assertEquals(1, controls(panel).filter(JTextArea.class::isInstance).count());
		});
	}

	@Test
	public void watchTabKeepsThePlayheadWhenTheWindowCloses() throws Exception
	{
		WatchPanel panel = watchPanel();
		watch(GameState.LOGGED_IN);
		viewer.scrub(90);
		next();
		SwingUtilities.invokeAndWait(() -> {
			assertEquals(5000, component(panel, JSlider.class).getValue());
			button(panel, "Close").doClick(0);
		});
		next();
		assertFalse(visible());
		SwingUtilities.invokeAndWait(() -> {
			assertEquals(5000, component(panel, JSlider.class).getValue());
			button(panel, "Show window").doClick(0);
		});
		next();
		assertTrue(visible());
		// Reopening resumes play, so the playhead is at or just past where it was.
		assertEquals(90, viewer.seconds(), 1);
	}

	private static Stream<Component> controls(JPanel panel)
	{
		return Arrays.stream(panel.getComponents()).filter(Component::isVisible)
			.flatMap(child -> child instanceof JPanel ? controls((JPanel) child) : Stream.of(child));
	}

	private static <T> T component(WatchPanel panel, Class<T> type)
	{
		return controls(panel).filter(type::isInstance).map(type::cast).findFirst().orElseThrow(AssertionError::new);
	}

	private static JButton button(WatchPanel panel, String text)
	{
		return controls(panel).filter(JButton.class::isInstance).map(JButton.class::cast)
			.filter(button -> text.equals(button.getText())).findFirst().orElseThrow(() -> new AssertionError(text));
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
		assertFalse(visible());
		verify(mouse).unregisterMouseListener(window);
		verify(mouse).unregisterMouseWheelListener(window);
		verify(overlays).remove(window);
	}
}
