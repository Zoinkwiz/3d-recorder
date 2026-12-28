package gg.embertide.runelite;

import java.util.Map;
import java.util.concurrent.TimeUnit;

final class PluginClipRequests {
	private static final long COOLDOWN = TimeUnit.SECONDS.toNanos(10);
	private long last = Long.MIN_VALUE;

	synchronized ClipTriggers.Trigger accept(Map<String, Object> data, long now) {
		if (last != Long.MIN_VALUE && now - last < COOLDOWN) return null;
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
