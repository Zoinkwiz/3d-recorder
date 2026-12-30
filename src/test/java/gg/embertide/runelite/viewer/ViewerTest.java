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
import javax.swing.JCheckBox;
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
		PartyClip clip = new PartyClip(TestJson.GSON, data.getBytes(StandardCharsets.UTF_8));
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
			assertTrue(component(panel, JTextArea.class).getText().contains("Release Shift, then drag to orbit"));
			camera.doClick(0);
			assertEquals(1, controls(panel).filter(JTextArea.class::isInstance).count());
		});
	}

	@Test
	public void gameEffectsAreAnIndependentPlaybackChoice() throws Exception
	{
		WatchPanel panel = watchPanel();
		watch(GameState.LOGGED_IN);
		String rows = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'}\n"
			+ "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0,'payload':{'sound':4}}\n"
			+ "{'type':'mccr.capture_end','elapsed_s':5}\n";
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(rows.getBytes(StandardCharsets.UTF_8)));
		load();
		verify(client, never()).playSoundEffect(anyInt(), anyInt());
		SwingUtilities.invokeAndWait(() -> {
			JCheckBox effects = controls(panel).filter(JCheckBox.class::isInstance).map(JCheckBox.class::cast)
				.filter(box -> box.getText().equals("Play game effects")).findFirst().orElseThrow();
			assertFalse(effects.isSelected());
			effects.doClick(0);
		});
		next();
		net.runelite.api.Preferences preferences = mock(net.runelite.api.Preferences.class);
		when(preferences.getSoundEffectVolume()).thenReturn(50);
		when(client.getPreferences()).thenReturn(preferences);
		when(client.getVarpValue(net.runelite.api.gameval.VarPlayerID.OPTION_MASTER_VOLUME)).thenReturn(80);
		viewer.seek(1);
		next();
		viewer.seek(0);
		next();
		verify(client).playSoundEffect(4, 0);
	}

	@Test
	public void muteOnlyAppearsForLocalRecordingsWithVoice() throws Exception
	{
		WatchPanel panel = watchPanel();
		watch(GameState.LOGIN_SCREEN);
		SwingUtilities.invokeAndWait(() -> assertEquals(1, controls(panel).filter(JCheckBox.class::isInstance).count()));
		String rows = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'}\n"
			+ "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}\n"
			+ "{'type':'osrs.microphone','elapsed_s':1,'payload':{'start_s':0,'pcm16le':'AQI='}}\n";
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(rows.getBytes(StandardCharsets.UTF_8)));
		load();
		SwingUtilities.invokeAndWait(() -> {
			JCheckBox mute = controls(panel).filter(JCheckBox.class::isInstance).map(JCheckBox.class::cast)
				.filter(box -> box.getText().equals("Mute recorded voice")).findFirst().orElseThrow();
			assertFalse(mute.isSelected());
			mute.doClick(0);
		});
		next();
		SwingUtilities.invokeAndWait(() -> assertEquals(2, controls(panel).filter(JCheckBox.class::isInstance)
			.map(JCheckBox.class::cast).filter(JCheckBox::isSelected).count()));
	}

	private static JSlider slider(WatchPanel panel, String name)
	{
		return controls(panel).filter(JSlider.class::isInstance).map(JSlider.class::cast)
			.filter(s -> name.equals(s.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
	}

	private static JCheckBox check(WatchPanel panel, String name)
	{
		return controls(panel).filter(JCheckBox.class::isInstance).map(JCheckBox.class::cast)
			.filter(box -> box.getText().equals(name)).findFirst().orElseThrow();
	}

	@Test
	public void recordedInterfaceAndClickControlsFollowTheLocalFile() throws Exception
	{
		WatchPanel panel = watchPanel();
		watch(GameState.LOGGED_IN);
		byte[] both = screenRows(true, true);
		when(folder.openInputStream()).thenReturn(new ByteArrayInputStream(both),
			new ByteArrayInputStream(screenRows(false, true)), new ByteArrayInputStream(screenRows(true, false)));
		load();
		long before = viewer.controls();
		SwingUtilities.invokeAndWait(() -> {
			assertTrue(check(panel, "Show game interface").isSelected());
			assertTrue(check(panel, "Show clicks").isSelected());
			check(panel, "Show game interface").doClick(0);
			check(panel, "Hide replay controls").doClick(0);
		});
		next();
		next();
		SwingUtilities.invokeAndWait(() -> {
			assertFalse(check(panel, "Show game interface").isEnabled());
			assertFalse(check(panel, "Show clicks").isEnabled());
			check(panel, "Hide replay controls").doClick(0);
		});
		next();
		SwingUtilities.invokeAndWait(() -> {
			assertFalse(check(panel, "Show game interface").isSelected());
			assertTrue(check(panel, "Show clicks").isSelected());
			check(panel, "Show clicks").doClick(0);
		});
		next();
		assertEquals(before, viewer.controls());
		load();
		SwingUtilities.invokeAndWait(() -> {
			assertFalse(check(panel, "Show clicks").isSelected());
			assertEquals(1, screenControls(panel));
		});
		load();
		SwingUtilities.invokeAndWait(() -> {
			assertFalse(check(panel, "Show game interface").isSelected());
			assertEquals(1, screenControls(panel));
		});
		assertTrue(viewer.openParty(new PartyClip(TestJson.GSON, both), viewer.selection(), true));
		SwingUtilities.invokeAndWait(() -> assertEquals(0, screenControls(panel)));
	}

	private static long screenControls(WatchPanel panel)
	{
		return controls(panel).filter(JCheckBox.class::isInstance).map(JCheckBox.class::cast)
			.filter(box -> box.getText().equals("Show game interface") || box.getText().equals("Show clicks")).count();
	}

	static byte[] screenRows(boolean inventory, boolean clicks)
	{
		String rows = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'}\n"
			+ "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}\n"
			+ (inventory ? "{'type':'osrs.inventory','payload':{'items':[[995,10]" + ",[-1,0]".repeat(27) + "]}}\n" : "")
			+ (clicks ? "{'type':'osrs.click','elapsed_s':1.25,'payload':{'at':[240,100],'option':'Use'}}\n" : "")
			+ "{'type':'mccr.capture_end','elapsed_s':5}\n";
		return rows.getBytes(StandardCharsets.UTF_8);
	}

	@Test
	public void localDeathCueAndStepsUseTheRecordedClockAndOnlyPlaybackControlsBreakFollow() throws Exception
	{
		WatchPanel panel = watchPanel();
		watch(GameState.LOGGED_IN);
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(ReplayReviewTest.recording("death")));
		load();
		assertEquals(1.28, viewer.seconds(), 0);
		assertTrue(viewer.playing());
		long before = viewer.controls();
		SwingUtilities.invokeAndWait(() -> {
			assertFalse(check(panel, "Hits and prayers").isSelected());
			check(panel, "Hits and prayers").doClick(0);
			check(panel, "Hide replay controls").doClick(0);
		});
		next();
		next();
		assertEquals(before, viewer.controls());
		SwingUtilities.invokeAndWait(() -> {
			assertFalse(check(panel, "Hits and prayers").isEnabled());
			check(panel, "Hide replay controls").doClick(0);
			button(panel, "+1 tick").doClick(0);
			button(panel, "+1 tick").doClick(0);
			button(panel, "+1 tick").doClick(0);
		});
		next();
		next();
		next();
		next();
		assertEquals(before + 3, viewer.controls());
		assertEquals(3.2, viewer.seconds(), 0);
		assertFalse(viewer.playing());
		SwingUtilities.invokeAndWait(() -> {
			assertTrue(check(panel, "Hits and prayers").isSelected());
			assertTrue(controls(panel).filter(JLabel.class::isInstance).map(JLabel.class::cast)
				.anyMatch(label -> label.getText().equals("42 damage · 0 HP")));
			JButton previous = button(panel, "-1 tick");
			assertEquals(-1, net.runelite.client.ui.FontManager.getRunescapeFont().canDisplayUpTo(previous.getText()));
			previous.doClick(0);
		});
		next();
		assertEquals(2.42, viewer.seconds(), 0);
		SwingUtilities.invokeAndWait(() -> button(panel, "Review death").doClick(0));
		next();
		assertEquals(1.28, viewer.seconds(), 0);
		assertTrue(viewer.playing());
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(ReplayReviewTest.recording("clip_key")));
		load();
		assertEquals(0, viewer.seconds(), 0);
	}

	@Test
	public void watchMixIsSessionOnlyAndResetKeepsTheMuteAndEffectChoices() throws Exception
	{
		WatchPanel panel = watchPanel();
		// Stay logged out so this UI test never opens a speaker.
		watch(GameState.LOGIN_SCREEN);
		SwingUtilities.invokeAndWait(() -> {
			assertEquals(1, controls(panel).filter(JSlider.class::isInstance).count());
			assertTrue(controls(panel).filter(JButton.class::isInstance).map(JButton.class::cast)
				.noneMatch(b -> "Reset audio".equals(b.getText())));
		});
		String rows = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'}\n"
			+ "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}\n"
			+ "{'type':'osrs.sound','payload':{'sound':4}}\n"
			+ "{'type':'osrs.microphone','elapsed_s':1,'payload':{'start_s':0,'pcm16le':'AQI='}}\n";
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(rows.getBytes(StandardCharsets.UTF_8)));
		load();
		long before = viewer.controls();
		SwingUtilities.invokeAndWait(() -> {
			JSlider effects = slider(panel, "Game effect volume");
			JSlider voice = slider(panel, "Recorded voice volume");
			JSlider sync = slider(panel, "Voice sync in milliseconds");
			for (JSlider slider : new JSlider[]{effects, voice, sync})
			{
				assertTrue(slider.getToolTipText().contains("<br>"));
				slider.getParent().setSize(180, 24);
				slider.getParent().doLayout();
				assertTrue(slider.getWidth() >= 50);
			}
			assertEquals(-1000, sync.getMinimum());
			assertEquals(1000, sync.getMaximum());
			effects.setValue(25);
			voice.setValue(75);
			sync.setValue(150);
			controls(panel).filter(JCheckBox.class::isInstance).map(JCheckBox.class::cast)
				.filter(box -> !"Loop".equals(box.getText())).forEach(box -> box.doClick(0));
		});
		next();
		next();
		WatchPanel reopened = watchPanel();
		SwingUtilities.invokeAndWait(() -> {
			JSlider effects = slider(reopened, "Game effect volume");
			JSlider voice = slider(reopened, "Recorded voice volume");
			JSlider sync = slider(reopened, "Voice sync in milliseconds");
			assertEquals(25, effects.getValue());
			assertEquals(75, voice.getValue());
			assertEquals(150, sync.getValue());
			button(reopened, "Reset audio").doClick(0);
			assertEquals(100, effects.getValue());
			assertEquals(100, voice.getValue());
			assertEquals(0, sync.getValue());
			assertEquals(3, controls(reopened).filter(JCheckBox.class::isInstance)
				.map(JCheckBox.class::cast).filter(JCheckBox::isSelected).count());
		});
		assertEquals(before, viewer.controls());
		verify(client, never()).playSoundEffect(anyInt(), anyInt());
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
