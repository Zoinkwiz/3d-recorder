package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import gg.embertide.runelite.viewer.Viewer;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Set;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import net.runelite.client.config.Keybind;
import net.runelite.client.util.Filepath;
import org.junit.Test;

public class ClipPanelTest
{
	@Test
	public void toolbarIconLoadsFromPluginResources()
	{
		var icon = net.runelite.client.util.ImageUtil.loadImageResource(EmbertidePlugin.class, "toolbar.png");
		assertEquals(16, icon.getWidth());
		assertEquals(16, icon.getHeight());
		assertTrue(icon.getColorModel().hasAlpha());
	}

	@Test
	public void showsUploadAndGuideAndRemembersOnlyTheInterfaceChoice() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.SavedFile file = new EmbertidePlugin.SavedFile("clip.e4d", 15, "Boss");
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(), false, false, false);
		state.clips = List.of(file);
		when(plugin.panelState()).thenReturn(state);
		when(plugin.linkState(file.name)).thenReturn(ClipLinks.State.NONE);

		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				press(panel, "Upload");
				verify(plugin).shareClip(file.name, file.title);
				ClipLinks links = new ClipLinks();
				links.asking(file.name, ClipLinks.Screen.ASK, false);
				when(plugin.linkState(file.name)).thenReturn(links.state(file.name, 0));
				panel.showUploads();
				assertNotNull(find(panel, JLabel.class, EmbertidePanel.help("warnUpload")));
				assertNotNull(find(panel, JButton.class, "What gets shared?"));
				assertNull(find(panel, JCheckBox.class, "Include microphone audio"));
				find(panel, JCheckBox.class, "Remember choice").setSelected(true);
				find(panel, JButton.class, "Upload the scene only").doClick(0);
				verify(plugin).answerLink(file.name, file.title, false, true, false);
				links.asking(file.name, ClipLinks.Screen.ASK, true);
				when(plugin.linkState(file.name)).thenReturn(links.state(file.name, 0));
				panel.showUploads();
				JCheckBox microphone = find(panel, JCheckBox.class, "Include microphone audio");
				assertFalse(microphone.isSelected());
				microphone.doClick(0);
				find(panel, JCheckBox.class, "Remember choice").setSelected(true);
				find(panel, JButton.class, "Upload without interface").doClick(0);
				verify(plugin).answerLink(file.name, file.title, false, true, true);
				links.asking(file.name, ClipLinks.Screen.INCLUDE, true);
				when(plugin.linkState(file.name)).thenReturn(links.state(file.name, 0));
				panel.showUploads();
				assertFalse(find(panel, JCheckBox.class, "Include microphone audio").isSelected());
				find(panel, JButton.class, "Upload and copy link").doClick(0);
				verify(plugin).answerLink(file.name, file.title, true, false, false);
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void microphoneBadgeDescribesTheFileAndTheLinkHasItsOwnVoiceChoice() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.SavedFile clip = new EmbertidePlugin.SavedFile("boss.e4d", 15, "Boss", true);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(), false, true, false);
		state.clips = List.of(clip);
		when(plugin.panelState()).thenReturn(state);
		ClipLinks links = new ClipLinks();
		when(plugin.linkState(clip.name)).thenAnswer(call -> links.state(clip.name, System.currentTimeMillis()));
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				assertNotNull(find(panel, JLabel.class, "MIC"));
				assertNull(find(panel, JLabel.class, "Link includes voice"));
				assertNull(find(panel, JLabel.class, "Link excludes voice"));
				press(panel, "Watch");
				assertNotNull(find(panel, JButton.class, "Watch Boss"));
				assertNotNull(find(panel, JLabel.class, "MIC"));
				long expiry = System.currentTimeMillis() + 86_400_000L;
				for (boolean include : new boolean[]{false, true})
				{
					links.ready(new ClipLinks.Kept(clip.name, clip.title, 15, "url", expiry, "id", null, true, include));
					panel.showUploads();
					assertNotNull(find(panel, JLabel.class, "MIC"));
					assertNotNull(find(panel, JLabel.class, include ? "Link includes voice" : "Link excludes voice"));
					assertNull(find(panel, JLabel.class, include ? "Link excludes voice" : "Link includes voice"));
				}
				links.forget(clip.name);
				panel.showUploads();
				assertNull(find(panel, JLabel.class, "Link includes voice"));
				assertNotNull(find(panel, JLabel.class, "MIC"));
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void deletingAGuestLinkAsksFirstAndCanBeCalledOff() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.SavedFile file = new EmbertidePlugin.SavedFile("clip.e4d", 15, "Boss");
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(), false, false, false);
		state.clips = List.of(file);
		when(plugin.panelState()).thenReturn(state);
		long week = System.currentTimeMillis() + 7 * 86_400_000L;
		when(plugin.linkState(file.name)).thenReturn(new ClipLinks.State(ClipLinks.Kind.READY, 100, "url", week, null));
		when(plugin.keptLink(file.name)).thenReturn(new ClipLinks.Kept(file.name, file.title, 15, "url", week, "id", "key"));

		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				assertNotNull(find(panel, JLabel.class, "Link expires in 7 days"));
				assertNull(find(panel, JLabel.class, "MIC"));
				assertNull(find(panel, JLabel.class, "Link excludes voice"));
				assertNotNull(find(panel, JButton.class, "Watch"));
				press(panel, "Copy link");
				verify(plugin).copyExistingLink(file.name, file.title);
				assertNull(find(panel, JButton.class, "Delete link…"));
				press(panel, "More actions");
				assertNotNull(find(panel, JButton.class, "Open link"));
				assertNotNull(find(panel, JButton.class, "Save to account"));
				press(panel, "Delete link…");
				assertNotNull(find(panel, JLabel.class, "Delete this link for everyone?"));
				assertNull(find(panel, JButton.class, "Clear"));
				press(panel, "Keep");
				assertNotNull(find(panel, JButton.class, "Clear"));
				assertNull(find(panel, JLabel.class, "Delete this link for everyone?"));
				verify(plugin, never()).deleteLink(file.name, file.title);
				press(panel, "More actions");
				press(panel, "Delete link…");
				press(panel, "Delete link");
				verify(plugin).deleteLink(file.name, file.title);
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void linksWithNoDeadlineCanBeCheckedAndRevokedLinksOfferAnExplicitUpload() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.SavedFile file = new EmbertidePlugin.SavedFile("clip.e4d", 15, "Boss");
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(), false, false, false);
		state.clips = List.of(file);
		when(plugin.panelState()).thenReturn(state);
		when(plugin.linkState(file.name)).thenReturn(new ClipLinks.State(ClipLinks.Kind.READY, 100, "url", ClipShare.PERMANENT, null));
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				assertNotNull(find(panel, JLabel.class, "Link stays on"));
				press(panel, "Copy link");
				verify(plugin).copyExistingLink(file.name, file.title);
				when(plugin.linkState(file.name)).thenReturn(new ClipLinks.State(ClipLinks.Kind.UNAVAILABLE, 0, null, 0, null));
				panel.showUploads();
				assertNull(find(panel, JButton.class, "Copy link"));
				verify(plugin, never()).shareClip(file.name, file.title);
				press(panel, "Upload again");
				verify(plugin).shareClip(file.name, file.title);
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void recordTabCanArmAndDisarmManualClipsWithAMicrophoneReminder() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("Not recording", "", "", List.of(), false, true, false);
		state.showManualBuffer = true;
		state.microphoneEnabled = true;
		when(plugin.panelState()).thenReturn(state);
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				JCheckBox buffer = find(panel, JCheckBox.class, "Manual clip buffer");
				JTextArea reminder = find(panel, JTextArea.class, "Record microphone is on");
				assertTrue(reminder.isVisible());
				assertTrue(buffer.isVisible());
				assertFalse(buffer.isSelected());
				JButton save = find(panel, JButton.class, "Save clip");
				assertFalse(save.isEnabled());
				assertTrue(save.getToolTipText().contains("Manual clip buffer"));
				assertTrue(save.getToolTipText().contains("Set Clip that hotkey"));
				assertNotNull(find(panel, JLabel.class, "Clip buffer off"));
				assertNotNull(find(panel, JLabel.class, "Idle"));
				buffer.doClick(0);
				verify(plugin).setManualBuffer(true);
				state.manualBuffer = true;
				state.canClip = true;
				state.clipHotkey = new Keybind(java.awt.event.KeyEvent.VK_F6, java.awt.event.InputEvent.CTRL_DOWN_MASK);
				panel.showUploads();
				assertTrue(save.getToolTipText().contains(state.clipHotkey.toString()));
				assertNotNull(find(panel, JLabel.class, "Buffering"));
				state.clipHotkey = Keybind.NOT_SET;
				panel.showUploads();
				assertTrue(save.getToolTipText().contains("Set Clip that hotkey"));
				assertFalse(reminder.isVisible());
				press(panel, "Save clip");
				verify(plugin).clipThat();
				buffer.doClick(0);
				verify(plugin).setManualBuffer(false);
				state.manualBuffer = false;
				state.showManualBuffer = false;
				panel.showUploads();
				assertFalse(buffer.isVisible());
				verify(plugin, never()).toggleRecording();
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void localDeleteUsesTheExactFileAndLeavesConfirmationToThePicker() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		Filepath path = mock(Filepath.class);
		EmbertidePlugin.SavedFile clip = new EmbertidePlugin.SavedFile("one.e4d", 15, "Boss").at(path);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(), false, true, false);
		state.clips = List.of(clip);
		when(plugin.panelState()).thenReturn(state);
		when(plugin.linkState(clip.name)).thenReturn(ClipLinks.State.NONE);
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				press(panel, "More actions");
				assertNotNull(find(panel, JButton.class, "Remove from list"));
				press(panel, "Delete local…");
				verify(viewer).choose(panel, path);
				verify(plugin, never()).clearRecentClips(List.of(clip));
				verify(plugin, never()).deleteLink(clip.name, clip.title);
				when(plugin.linkState(clip.name)).thenReturn(new ClipLinks.State(ClipLinks.Kind.ASKING, 0, null, 0, null));
				panel.showUploads();
				assertNull(find(panel, JButton.class, "Delete local…"));
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void bothTabsClearOnlyEligibleClipsIncludingEarlierRows() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.SavedFile part = new EmbertidePlugin.SavedFile("part.e4d", 60);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(part), false, false, false);
		EmbertidePlugin.SavedFile old = new EmbertidePlugin.SavedFile("old.e4d", 1, "Old");
		EmbertidePlugin.SavedFile busy = new EmbertidePlugin.SavedFile("busy.e4d", 2, "Busy");
		EmbertidePlugin.SavedFile first = new EmbertidePlugin.SavedFile("first.e4d", 3, "First");
		EmbertidePlugin.SavedFile last = new EmbertidePlugin.SavedFile("last.e4d", 4, "Last");
		EmbertidePlugin.SavedFile pin = new EmbertidePlugin.SavedFile("pin.e4d", 5, "Pinned");
		state.pin = pin;
		state.clips = List.of(old, busy, first, last, pin);
		when(plugin.panelState()).thenReturn(state);
		for (EmbertidePlugin.SavedFile clip : List.of(old, first, last))
		{
			when(plugin.linkState(clip.name)).thenReturn(ClipLinks.State.NONE);
		}
		when(plugin.linkState(busy.name)).thenReturn(new ClipLinks.State(ClipLinks.Kind.UPLOADING, 20, null, 0, null));
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				assertNull(find(panel, JButton.class, "Restore"));
				press(panel, "More actions");
				state.clips = List.of(old, busy, first, pin);
				state.hasClearedClips = true;
				press(panel, "Remove from list");
				verify(plugin).clearRecentClips(List.of(last));
				assertNull(find(panel, JLabel.class, "Last"));
				press(panel, "Watch");
				assertNull(find(panel, JButton.class, "Watch Last"));
				assertNull(find(panel, JButton.class, "Remove Pinned from Recent clips"));
				assertNull(find(panel, JButton.class, "Remove Busy from Recent clips"));
				assertNull(find(panel, JButton.class, "Watch Old"));
				state.clips = List.of(busy, pin);
				press(panel, "Clear");
				verify(plugin).clearRecentClips(Set.of(old, first));
				assertNull(find(panel, JButton.class, "Clear"));
				assertNotNull(find(panel, JButton.class, "Watch Busy"));
				assertNotNull(find(panel, JButton.class, "Watch Pinned"));
				state.clips = List.of(old, busy, first, last, pin);
				state.hasClearedClips = false;
				press(panel, "Restore");
				verify(plugin).restoreRecentClips();
				press(panel, "Remove First from Recent clips");
				verify(plugin).clearRecentClips(List.of(first));
				panel.showUploads();
				assertNotNull(find(panel, JLabel.class, "This session"));
				assertNotNull(find(panel, JLabel.class, "Uploading 20%"));
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void recorderHelpFitsANarrowPanelAndDoesNotChangeSettings() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		when(plugin.panelState()).thenReturn(new EmbertidePlugin.PanelState("", "", "", List.of(), false, true, false));
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				JTextArea guide = find(panel, JTextArea.class, "Tell me in chat");
				assertFalse(guide.isVisible());
				press(panel, "REC, chat and clicks");
				assertTrue(guide.isVisible());
				assertTrue(guide.getLineWrap() && guide.getWrapStyleWord());
				assertTrue(guide.getText().contains("Show a recording light"));
				assertTrue(guide.getText().contains("Clicks → Hide"));
				for (String name : List.of("Folder path", "Open Studio", "Discord", "Connect"))
				{
					JButton action = find(panel, JButton.class, name);
					javax.swing.JToolTip tip = action.createToolTip();
					tip.setTipText(action.getToolTipText());
					assertTrue(name, tip.getPreferredSize().width <= 360);
				}
				press(panel, "REC, chat and clicks");
				assertFalse(guide.isVisible());
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void showsTheAvailableBufferSeparatelyFromTheManualSaveLength() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(), false, true, false);
		state.canClip = true;
		state.clipBefore = 20;
		state.clipAfter = 5;
		state.clipHistory = 20;
		state.clipTarget = 300;
		state.clipAvailable = 98;
		when(plugin.panelState()).thenReturn(state);
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				assertNotNull(find(panel, JLabel.class, "20s before · 5s after"));
				JLabel progress = find(panel, JLabel.class, "Buffer 1:38 / 5:00");
				assertTrue(progress.isVisible());
				state.clipBefore = state.clipHistory = state.clipTarget = state.clipAvailable = 600;
				panel.showUploads();
				assertFalse(progress.isVisible());
				assertNotNull(find(panel, JLabel.class, "10:00 before · 5s after"));
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void recordingAndRecentClipsWorkFromBothTabs() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("Recording · 0:26", "",
			"active.partial", List.of(), true, true, false);
		state.canClip = true;
		state.clipBefore = 20;
		state.clipHistory = 7;
		state.clipAfter = 5;
		state.clips = List.of(new EmbertidePlugin.SavedFile("one.e4d", 10, "First"),
			new EmbertidePlugin.SavedFile("two.e4d", 15, "Second"),
			new EmbertidePlugin.SavedFile("three.e4d", 20, "Third"),
			new EmbertidePlugin.SavedFile("four.e4d", 31, "Fletching level 96"));
		when(plugin.panelState()).thenReturn(state);
		for (EmbertidePlugin.SavedFile file : state.clips) { when(plugin.linkState(file.name)).thenReturn(ClipLinks.State.NONE); }

		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				assertEquals(PanelIcon.RECORD, find(panel, JLabel.class, "Recording · 0:26").getIcon());
				JLabel history = find(panel, JLabel.class, "7s before · 5s after");
				assertTrue(history.getToolTipText().contains("20s"));
				state.clipHistory = 28;
				panel.showUploads();
				assertEquals("28s before · 5s after", history.getText());
				assertNull(find(panel, JLabel.class, "This session"));
				press(panel, "Save clip");
				verify(plugin).clipThat();
				press(panel, "Stop");
				verify(plugin).toggleRecording();
				assertNull(find(panel, JLabel.class, "First"));
				press(panel, "Show 1 earlier");
				assertNotNull(find(panel, JLabel.class, "First"));
				press(panel, "Show fewer");
				assertNull(find(panel, JLabel.class, "First"));
				press(panel, "Watch");
				verify(viewer).load("four.e4d", "Fletching level 96");
				assertNull(find(panel, JButton.class, "Save clip"));
				assertNull(find(panel, JButton.class, "Watch First"));
				press(panel, "Show 1 earlier");
				press(panel, "Watch First");
				verify(viewer).load("one.e4d", "First");
				for (String action : List.of("Folder path", "Open Studio", "Discord"))
				{
					assertNotNull(action, find(panel, JButton.class, action));
				}
				ClipLinks links = new ClipLinks();
				links.asking("one.e4d", ClipLinks.Screen.ASK, false);
				when(plugin.linkState("one.e4d")).thenReturn(links.state("one.e4d", 0));
				panel.showUploads();
				assertNotNull(find(panel, JLabel.class, "First"));
				press(panel, "Cancel");
				verify(plugin).answerLink("one.e4d", "First", null, false, false);
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void webhookListHidesTheSecretAndLetsYouStopSharing() throws Exception
	{
		ClipWebhooks routes = new ClipWebhooks(request -> { throw new AssertionError("Unexpected network call"); });
		routes.add("https://hooks.example.org/hidden-path?key=hidden-query", java.util.Set.of("plugin", "death"));
		SwingUtilities.invokeAndWait(() -> {
			WebhookPanel panel = new WebhookPanel(routes);
			assertNotNull(find(panel, JLabel.class, "hooks.example.org"));
			assertNotNull(find(panel, JLabel.class, "Deaths, Other plugins"));
			assertNull(find(panel, JLabel.class, "hidden-"));
			press(panel, "Remove");
			assertNull(routes.plan("plugin"));
			assertNotNull(find(panel, JLabel.class, "No webhooks enabled"));
		});
	}

	@Test
	public void pinnedLocalRecordingIsFirstOnBothTabsAndCannotBeUploaded() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("Ready", "", "", List.of(), false, true, false);
		EmbertidePlugin.SavedFile pin = new EmbertidePlugin.SavedFile("Boss.embertide", 512, "My boss");
		state.pin = pin;
		state.clips = List.of(new EmbertidePlugin.SavedFile("latest.e4d", 25, "Latest"), pin);
		when(plugin.panelState()).thenReturn(state);
		when(plugin.linkState("latest.e4d")).thenReturn(ClipLinks.State.NONE);
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				assertEquals(PanelIcon.PIN, find(panel, JLabel.class, "My boss").getIcon());
				assertNotNull(find(panel, JLabel.class, "8:32"));
				press(panel, "Watch");
				verify(viewer).load(pin.name, pin.title);
				press(panel, "Watch My boss");
				verify(viewer, org.mockito.Mockito.times(2)).load(pin.name, pin.title);
				panel.showUploads();
				press(panel, "Unpin");
				verify(plugin).togglePin(pin.name, pin.title);
				verify(plugin, never()).linkState(pin.name);
			}
			finally { panel.dispose(); }
		});
	}

	@Test
	public void linkOnlyCardsRemainUsableWithoutOfferingAnotherLocalUpload() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(), false, false, false);
		state.linksOnly = List.of(new ClipLinks.Kept("clip.e4d", "Boss", 25, "https://embertide.gg/replay/example",
			Long.MAX_VALUE, "example", "owner", true, true));
		ClipLinks links = new ClipLinks();
		links.ready(state.linksOnly.get(0));
		when(plugin.linkState("clip.e4d")).thenAnswer(call -> links.state("clip.e4d", 11));
		when(plugin.panelState()).thenReturn(state);
		SwingUtilities.invokeAndWait(() ->
		{
			when(viewer.panel()).thenReturn(new JPanel());
			EmbertidePanel panel = new EmbertidePanel(plugin);
			try
			{
				assertNotNull(find(panel, JLabel.class, "Shared links"));
				assertNotNull(find(panel, JLabel.class, "Link includes voice"));
				assertNull(find(panel, JButton.class, "Upload"));
				press(panel, "Copy link");
				verify(plugin).copyExistingLink("clip.e4d", "Boss");
				press(panel, "Delete link…");
				press(panel, "Keep");
				verify(plugin, never()).deleteLink("clip.e4d", "Boss");
				press(panel, "Delete link…");
				press(panel, "Delete link");
				verify(plugin).deleteLink("clip.e4d", "Boss");
				ClipLinks.Kept guest = links.verifying("clip.e4d");
				links.checked(guest, guest.asShare("example", 10));
				state.linksOnly = links.saved();
				panel.showUploads();
				assertNull(find(panel, JButton.class, "Save to account"));
				assertNull(find(panel, JButton.class, "Open link"));
				press(panel, "Check link");
				links.checked(links.verifying("clip.e4d"), null);
				panel.showUploads();
				assertNotNull(find(panel, JLabel.class, "Link unavailable"));
				assertNull(find(panel, JButton.class, "Upload again"));
				assertNull(find(panel, JButton.class, "Copy link"));
			}
			finally { panel.dispose(); }
		});
	}

	private static void press(Container panel, String label)
	{
		JButton action = find(panel, JButton.class, label);
		assertNotNull(label, action);
		action.doClick(0);
	}

	private static <T extends Component> T find(Container panel, Class<T> type, String label)
	{
		for (Component child : panel.getComponents())
		{
			if (type.isInstance(child))
			{
				if (child instanceof JLabel)
				{
					String text = ((JLabel) child).getText();
					if (text != null && text.contains(label)) { return type.cast(child); }
				}
				else if (child instanceof JTextArea && ((JTextArea) child).getText().contains(label)) { return type.cast(child); }
				else if (label.equals(child.getAccessibleContext().getAccessibleName())) { return type.cast(child); }
			}
			if (child instanceof Container)
			{
				T found = find((Container) child, type, label);
				if (found != null) { return found; }
			}
		}
		return null;
	}
}
