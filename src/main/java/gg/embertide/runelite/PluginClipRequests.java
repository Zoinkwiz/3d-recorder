package gg.embertide.runelite;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/** One per active buffer session. RuneLite delivers messages on the posting plugin's thread. */
final class PluginClipRequests
{
	private static final long COOLDOWN = TimeUnit.SECONDS.toNanos(10);
	private long last = Long.MIN_VALUE;

	/** Limit requests before scheduling any client work. Never retain the sender's map. */
	synchronized ClipTriggers.Trigger accept(Map<String, Object> data, long now)
	{
		if (last != Long.MIN_VALUE && now - last < COOLDOWN) { return null; }
		last = now;

		// Titles appear in both RuneLite chat and Swing labels. Only accept plain, single-line text.
		Object title = data.get("title");
		String text = title instanceof String ? (String) title : "";
		if (text.length() > 80 || text.codePoints().allMatch(Character::isSpaceChar)
			|| !text.matches("[^<>\\p{C}\\p{Zl}\\p{Zp}]+"))
		{
			text = "Plugin clip";
		}

		// This label goes through the recorder's normal slugger. The sender never supplies a path.
		Object name = data.get("fileName");
		String tag = "plugin";
		if (name instanceof String && ((String) name).matches("[A-Za-z0-9 _-]{1,48}"))
		{
			tag += "-" + name;
		}
		return new ClipTriggers.Trigger("plugin", text.strip(), tag);
	}
}
