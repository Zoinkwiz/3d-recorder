package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import gg.embertide.runelite.viewer.Viewer;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.Test;

public class ClipPanelTest
{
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
				links.asking(file.name, ClipLinks.Screen.ASK);
				when(plugin.linkState(file.name)).thenReturn(links.state(file.name, 0));
				panel.showUploads();
				assertNotNull(find(panel, JLabel.class, EmbertideConfig.UPLOAD_WARNING));
				assertNotNull(find(panel, JButton.class, "What gets shared?"));
				find(panel, JCheckBox.class, "Remember choice").setSelected(true);
				find(panel, JButton.class, "Upload the scene only").doClick(0);
				verify(plugin).answerLink(file.name, file.title, false, true);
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
				assertNotNull(find(panel, JButton.class, "Watch"));
				press(panel, "Copy link");
				verify(plugin).copyExistingLink(file.name, file.title);
				assertNull(find(panel, JButton.class, "Delete link…"));
				press(panel, "More actions");
				assertNotNull(find(panel, JButton.class, "Open link"));
				assertNotNull(find(panel, JButton.class, "Save to account"));
				press(panel, "Delete link…");
				assertNotNull(find(panel, JLabel.class, "Delete this link for everyone?"));
				press(panel, "Keep");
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
	public void recordingAndRecentClipsWorkFromBothTabs() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		Viewer viewer = mock(Viewer.class);
		when(plugin.viewer()).thenReturn(viewer);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("Recording · 0:26", "",
			"active.partial", List.of(), true, true, false);
		state.canClip = true;
		state.clipBefore = 20;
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
				assertNotNull(find(panel, JLabel.class, "20s before · 5s after"));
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
				links.asking("one.e4d", ClipLinks.Screen.ASK);
				when(plugin.linkState("one.e4d")).thenReturn(links.state("one.e4d", 0));
				panel.showUploads();
				assertNotNull(find(panel, JLabel.class, "First"));
				press(panel, "Cancel");
				verify(plugin).answerLink("one.e4d", "First", null, false);
			}
			finally { panel.dispose(); }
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
