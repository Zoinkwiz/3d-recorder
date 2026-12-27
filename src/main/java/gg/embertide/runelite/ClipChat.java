package gg.embertide.runelite;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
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
import net.runelite.client.chat.ChatColorType;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.Text;

/** Local save notices. Chat text never supplies a path, command or URL. */
final class ClipChat
{
	private static final String WATCH = "Watch replay";
	private static final String PREFIX = "<u>" + WATCH + " #";
	// A chat line can survive disabling and re-enabling the plugin.
	private static final AtomicLong NEXT = new AtomicLong();
	private static final int LINES = InterfaceID.Chatbox.LINE499 - InterfaceID.Chatbox.LINE0 + 1;

	@RequiredArgsConstructor
	private static final class Clip
	{
		final Filepath file;
		final String title;
		final String notice;
	}

	private final Map<String, Clip> clips = new LinkedHashMap<>();

	/** Called by the file worker only after the recording is sealed. */
	synchronized QueuedMessage saved(Filepath file, String title)
	{
		String link = PREFIX + NEXT.incrementAndGet() + "</u>";
		// Only our own link has markup. Escape any title, including one chosen by a plugin.
		String text = new ChatMessageBuilder().append("Clip saved · ").append(ChatColorType.HIGHLIGHT).build() + link
			+ new ChatMessageBuilder().append(ChatColorType.NORMAL).append(" · ").append(title).build();
		clips.put(link, new Clip(file, title, plain(text)));
		if (clips.size() > LINES) { clips.remove(clips.keySet().iterator().next()); }
		return QueuedMessage.builder().type(ChatMessageType.CONSOLE).runeLiteFormattedMessage(text).build();
	}

	private static String plain(String text)
	{
		return Text.removeTags(text).replace('\u00a0', ' ');
	}

	synchronized void forget(Filepath file)
	{
		clips.values().removeIf(clip -> clip.file.equals(file));
	}

	synchronized void clear() { clips.clear(); }

	/** Console messages have no native menu entry. Add a local action only over the underlined words. */
	synchronized void menu(Client client, BiConsumer<Filepath, String> watch)
	{
		if (clips.isEmpty() || client.isMenuOpen() || client.isDraggingWidget() || client.isWidgetSelected()) { return; }
		Widget area = client.getWidget(InterfaceID.Chatbox.SCROLLAREA);
		Point mouse = client.getMouseCanvasPosition();
		if (area == null || area.isHidden() || mouse == null || !area.contains(mouse)) { return; }
		Widget[] children = area.getChildren();
		if (children == null) { return; }
		for (Widget line : children)
		{
			if (line == null || line.getType() != WidgetType.TEXT || line.isSelfHidden() || !line.contains(mouse)) { continue; }
			String text = line.getText();
			if (text == null) continue;
			text = text.replace('\u00a0', ' ');
			int start = text.indexOf(PREFIX);
			if (start < 0) { continue; }
			int end = text.indexOf("</u>", start);
			if (end < 0) { continue; }
			String link = text.substring(start, end + 4);
			Clip clip = clips.get(link);
			if (clip == null || !plain(text).endsWith(clip.notice) || !overLink(line, mouse, text.substring(0, start), link)) { continue; }
			Menu menu = client.getMenu();
			for (MenuEntry entry : menu.getMenuEntries())
			{
				if (entry.getType() != MenuAction.CANCEL) { return; }
			}
			menu.createMenuEntry(-1).setType(MenuAction.RUNELITE).setOption(WATCH)
				.setParam1(InterfaceID.Chatbox.SCROLLAREA).setParam0(line.getIndex())
				.setForceLeftClick(true).onClick(entry -> open(link, clip, watch));
			return;
		}
	}

	/** The link follows a short, fixed label and any chat timestamp. A long title may wrap below it. */
	private static boolean overLink(Widget line, Point mouse, String prefix, String link)
	{
		FontTypeFace font = line.getFont();
		if (font == null) { return false; }
		Point origin = line.getCanvasLocation();
		int left = origin.getX() + font.getTextWidth(prefix);
		int height = line.getLineHeight() > 0 ? line.getLineHeight() : font.getBaseline();
		return mouse.getX() >= left && mouse.getX() < left + font.getTextWidth(link)
			&& mouse.getY() < origin.getY() + height;
	}

	/** Deletion or shutdown can invalidate a menu that is already open. */
	private void open(String link, Clip clip, BiConsumer<Filepath, String> watch)
	{
		synchronized (this)
		{
			if (clips.get(link) != clip) { return; }
		}
		watch.accept(clip.file, clip.title);
	}
}
