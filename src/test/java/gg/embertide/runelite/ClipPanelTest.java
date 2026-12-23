package gg.embertide.runelite;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import gg.embertide.runelite.viewer.Viewer;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.util.List;
import javax.swing.AbstractButton;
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
				assertNotNull(find(panel, JLabel.class, ">Upload<"));
				ClipLinks links = new ClipLinks();
				links.asking(file.name, ClipLinks.Screen.ASK);
				when(plugin.linkState(file.name)).thenReturn(links.state(file.name, 0));
				panel.showUploads();
				assertNotNull(find(panel, JLabel.class, EmbertideConfig.UPLOAD_WARNING));
				assertNotNull(find(panel, JLabel.class, "What gets shared?"));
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
				for (String label : List.of("Link · 7 days left", ">Watch<", ">Copy<", ">View link<", ">Save to account<"))
				{
					assertNotNull(label, find(panel, JLabel.class, label));
				}
				press(panel, ">Delete<");
				assertNotNull(find(panel, JLabel.class, "Delete the link for everyone?"));
				press(panel, ">Keep<");
				assertNull(find(panel, JLabel.class, "Delete the link for everyone?"));
				verify(plugin, never()).deleteLink(file.name, file.title);
				press(panel, ">Delete<");
				press(panel, ">Delete<");
				verify(plugin).deleteLink(file.name, file.title);
			}
			finally { panel.dispose(); }
		});
	}

	private static void press(Container panel, String label)
	{
		JLabel link = find(panel, JLabel.class, label);
		assertNotNull(label, link);
		link.dispatchEvent(new MouseEvent(link, MouseEvent.MOUSE_CLICKED, 0, 0, 2, 2, 1, false));
	}

	private static <T extends Component> T find(Container panel, Class<T> type, String label)
	{
		for (Component child : panel.getComponents())
		{
			if (type.isInstance(child))
			{
				String text = child instanceof JLabel ? ((JLabel) child).getText() : ((AbstractButton) child).getText();
				if (text != null && text.contains(label)) { return type.cast(child); }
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
