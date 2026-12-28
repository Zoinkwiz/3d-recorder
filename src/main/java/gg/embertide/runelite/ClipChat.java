package gg.embertide.runelite;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import net.runelite.api.*;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.*;
import net.runelite.client.chat.*;
import net.runelite.client.util.*;

final class ClipChat {
	private static final String WATCH = "Watch replay";
	private static final String PREFIX = "<u>" + WATCH + " #";
	private static final AtomicLong NEXT = new AtomicLong();
	private static final int LINES = InterfaceID.Chatbox.LINE499 - InterfaceID.Chatbox.LINE0 + 1;

	@RequiredArgsConstructor
	private static final class Clip {
		final Filepath file;
		final String title, notice;
	}

	private final Map<String, Clip> clips = new LinkedHashMap<>();

	synchronized QueuedMessage saved(Filepath file, String title) {
		String link = PREFIX + NEXT.incrementAndGet() + "</u>";
		String text = new ChatMessageBuilder().append("Clip saved · ").append(ChatColorType.HIGHLIGHT).build() + link
			+ new ChatMessageBuilder().append(ChatColorType.NORMAL).append(" · ").append(title).build();
		clips.put(link, new Clip(file, title, plain(text)));
		if (clips.size() > LINES) clips.remove(clips.keySet().iterator().next());
		return QueuedMessage.builder().type(ChatMessageType.CONSOLE).runeLiteFormattedMessage(text).build();
	}

	private static String plain(String text) { return Text.removeTags(text).replace('\u00a0', ' '); }

	synchronized void forget(Filepath file) {
		clips.values().removeIf(clip -> clip.file.equals(file));
	}

	synchronized void clear() { clips.clear(); }

	synchronized void menu(Client client, BiConsumer<Filepath, String> watch) {
		if (clips.isEmpty() || client.isMenuOpen() || client.isDraggingWidget() || client.isWidgetSelected()) return;
		var area = client.getWidget(InterfaceID.Chatbox.SCROLLAREA);
		var mouse = client.getMouseCanvasPosition();
		if (area == null || area.isHidden() || mouse == null || !area.contains(mouse)) return;
		var children = area.getChildren();
		if (children == null) return;
		for (var line : children) {
			if (line == null || line.getType() != WidgetType.TEXT || line.isSelfHidden() || !line.contains(mouse)) continue;
			var text = line.getText();
			if (text == null) continue;
			text = text.replace('\u00a0', ' ');
			int start = text.indexOf(PREFIX);
			if (start < 0) continue;
			int end = text.indexOf("</u>", start);
			if (end < 0) continue;
			String link = text.substring(start, end + 4);
			var clip = clips.get(link);
			if (clip == null || !plain(text).endsWith(clip.notice) || !overLink(line, mouse, text.substring(0, start), link)) { continue; }
			var menu = client.getMenu();
			for (var entry : menu.getMenuEntries()) {
				if (entry.getType() != MenuAction.CANCEL) return;
			}
			menu.createMenuEntry(-1).setType(MenuAction.RUNELITE).setOption(WATCH)
				.setParam1(InterfaceID.Chatbox.SCROLLAREA).setParam0(line.getIndex())
				.setForceLeftClick(true).onClick(entry -> open(link, clip, watch));
			return;
		}
	}

	private static boolean overLink(Widget line, Point mouse, String prefix, String link) {
		var font = line.getFont();
		if (font == null) return false;
		var origin = line.getCanvasLocation();
		int left = origin.getX() + font.getTextWidth(prefix);
		int height = line.getLineHeight() > 0 ? line.getLineHeight() : font.getBaseline();
		return mouse.getX() >= left && mouse.getX() < left + font.getTextWidth(link)
			&& mouse.getY() < origin.getY() + height;
	}

	private void open(String link, Clip clip, BiConsumer<Filepath, String> watch) {
		synchronized (this) {
			if (clips.get(link) != clip) return;
		}
		watch.accept(clip.file, clip.title);
	}
}
