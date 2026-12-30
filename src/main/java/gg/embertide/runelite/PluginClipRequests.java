package gg.embertide.runelite;

import java.util.*;
import java.util.concurrent.TimeUnit;

final class PluginClipRequests {
	private static final long COOLDOWN = TimeUnit.SECONDS.toNanos(10);
	private long last = Long.MIN_VALUE, lastDink = Long.MIN_VALUE;

	private static final ResourceBundle DINK = ResourceBundle.getBundle(
		"gg.embertide.runelite.dink", Locale.ROOT);

	synchronized ClipTriggers.Trigger dink(String event, long now) {
		if (event == null || !DINK.containsKey(event) || !ready(lastDink, now)) return null;
		lastDink = now;
		return new ClipTriggers.Trigger(ClipTriggers.DINK, DINK.getString(event));
	}

	private boolean ready(long at, long now) { return at == Long.MIN_VALUE || now - at >= COOLDOWN; }

	synchronized ClipTriggers.Trigger accept(Map<String, Object> data, long now) {
		if (!ready(last, now)) return null;
		last = now;

		var title = data.get("title");
		String text = title instanceof String ? (String) title : "";
		if (text.length() > 80 || text.codePoints().allMatch(Character::isSpaceChar)
			|| !text.matches("[^<>\\p{C}\\p{Zl}\\p{Zp}]+")) {
			text = "Plugin clip";
		}

		var name = data.get("fileName");
		String tag = "plugin";
		if (name instanceof String && ((String) name).matches("[A-Za-z0-9 _-]{1,48}")) {
			tag += "-" + name;
		}
		return new ClipTriggers.Trigger("plugin", text.strip(), tag);
	}
}
