package gg.embertide.runelite;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.FontTypeFace;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.Text;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ClipChatTest
{
	private final ClipChat chat = new ClipChat();
	private final Filepath first = mock(Filepath.class);
	private final Filepath second = mock(Filepath.class);
	private final Client client = mock(Client.class);
	private final Widget area = mock(Widget.class);
	private final Widget line = mock(Widget.class);
	private final Menu menu = mock(Menu.class);
	private final List<Filepath> opened = new ArrayList<>();
	private final List<String> titles = new ArrayList<>();
	private final List<Runnable> actions = new ArrayList<>();

	@Before
	public void setUp()
	{
		when(client.getWidget(InterfaceID.Chatbox.SCROLLAREA)).thenReturn(area);
		when(client.getMenu()).thenReturn(menu);
		when(area.contains(any(Point.class))).thenReturn(true);
		Widget other = mock(Widget.class);
		when(area.getChildren()).thenReturn(new Widget[]{null, other, line});
		when(line.getType()).thenReturn(WidgetType.TEXT);
		when(line.getCanvasLocation()).thenReturn(new Point(10, 300));
		when(line.contains(any(Point.class))).thenReturn(true);
		FontTypeFace font = mock(FontTypeFace.class);
		when(line.getFont()).thenReturn(font);
		when(font.getBaseline()).thenReturn(14);
		when(font.getTextWidth(anyString())).thenAnswer(call -> Text.removeTags(call.getArgument(0)).length() * 6);
		MenuEntry cancel = mock(MenuEntry.class);
		when(cancel.getType()).thenReturn(MenuAction.CANCEL);
		when(menu.getMenuEntries()).thenReturn(new MenuEntry[]{cancel});
		when(menu.createMenuEntry(-1)).thenAnswer(call ->
		{
			MenuEntry entry = mock(MenuEntry.class, RETURNS_SELF);
			when(entry.onClick(any())).thenAnswer(click ->
			{
				Consumer<MenuEntry> action = click.getArgument(0);
				actions.add(() -> action.accept(entry));
				return entry;
			});
			return entry;
		});
	}

	private void hover(String text)
	{
		hover(text, 182, 308);
	}

	private void hover(String text, int x, int y)
	{
		when(client.getMouseCanvasPosition()).thenReturn(new Point(x, y));
		when(line.getText()).thenReturn("<col=123456>[12:30:02]</col> " + text.replace("<colHIGHLIGHT>", "<col=ff0000>"));
		chat.menu(client, (file, title) -> { opened.add(file); titles.add(title); });
	}

	@Test
	public void identicalTitlesAndLaterSavesStillOpenEachOriginalFile()
	{
		QueuedMessage a = chat.saved(first, "Died");
		QueuedMessage b = chat.saved(second, "Died");
		assertEquals(ChatMessageType.CONSOLE, a.getType());
		assertNotEquals(a.getRuneLiteFormattedMessage(), b.getRuneLiteFormattedMessage());
		hover(a.getRuneLiteFormattedMessage());
		hover(b.getRuneLiteFormattedMessage());
		assertEquals(2, actions.size());
		assertTrue(opened.isEmpty());
		actions.get(1).run();
		actions.get(0).run();
		assertEquals(List.of(second, first), opened);
		assertEquals(List.of("Died", "Died"), titles);
		verifyNoInteractions(first, second);
	}

	@Test
	public void onlyOurUnderlinedActionIsClickableAndTitlesCannotAddMarkup()
	{
		String notice = chat.saved(first, "<u>Watch replay #1</u>").getRuneLiteFormattedMessage();
		assertTrue(notice.endsWith("<lt>u<gt>Watch replay #1<lt>/u<gt>"));
		hover(Text.removeTags(notice));
		hover(notice + " someone else's text");
		hover("<u>Watch replay #../../clip.e4d</u>");
		hover(notice, 60, 306);   // Timestamp.
		hover(notice, 340, 306);  // Title.
		hover(notice, 182, 323);  // Wrapped title.
		assertTrue(actions.isEmpty());
		hover(notice);
		assertEquals(1, actions.size());
	}

	@Test
	public void aHiddenOrScrolledLineOrExistingGameActionIsLeftAlone()
	{
		String notice = chat.saved(first, "Level up").getRuneLiteFormattedMessage();
		when(area.isHidden()).thenReturn(true);
		hover(notice);
		when(area.isHidden()).thenReturn(false);
		when(area.contains(any(Point.class))).thenReturn(false);
		hover(notice);
		when(area.contains(any(Point.class))).thenReturn(true);
		when(line.isSelfHidden()).thenReturn(true);
		hover(notice);
		when(line.isSelfHidden()).thenReturn(false);
		when(client.isWidgetSelected()).thenReturn(true);
		hover(notice);
		when(client.isWidgetSelected()).thenReturn(false);
		MenuEntry walk = mock(MenuEntry.class);
		when(walk.getType()).thenReturn(MenuAction.WALK);
		when(menu.getMenuEntries()).thenReturn(new MenuEntry[]{walk});
		hover(notice);
		verify(menu, never()).createMenuEntry(anyInt());
	}

	@Test
	public void deletingOneClipOrStoppingThePluginInvalidatesExistingMenus()
	{
		String a = chat.saved(first, "Clip").getRuneLiteFormattedMessage();
		String b = chat.saved(second, "Drop").getRuneLiteFormattedMessage();
		hover(a);
		hover(b);
		chat.forget(first);
		hover(a);
		actions.get(0).run();
		actions.get(1).run();
		chat.clear();
		actions.get(1).run();
		hover(b);
		assertEquals(2, actions.size());
		assertEquals(List.of(second), opened);
	}

	@Test
	public void notificationsAreBoundedAndNeverReassigned()
	{
		String old = chat.saved(first, "Clip").getRuneLiteFormattedMessage();
		for (int i = 0; i < 500; i++) { chat.saved(second, "Clip"); }
		hover(old);
		assertTrue(actions.isEmpty());
	}
}
