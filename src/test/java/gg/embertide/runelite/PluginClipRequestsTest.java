package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;
import org.junit.Test;

public class PluginClipRequestsTest
{
	@Test
	public void requestsAreOffByDefault()
	{
		assertFalse(mock(EmbertideConfig.class, CALLS_REAL_METHODS).clipDink());
		assertFalse(mock(EmbertideConfig.class, CALLS_REAL_METHODS).clipDinkLinks());
		assertFalse(mock(EmbertideConfig.class, CALLS_REAL_METHODS).clipPlugins());
		assertFalse(mock(EmbertideConfig.class, CALLS_REAL_METHODS).clipPluginResults());
		assertFalse(mock(EmbertideConfig.class, CALLS_REAL_METHODS).clipPluginFiles());
	}

	@Test
	public void unsafeTitlesFallBackWithoutLosingTheFileLabel()
	{
		for (Object title : List.of(4, "   ", "\u00a0", "<html>Link", "Line\nbreak", "a\u202eb", "x".repeat(81)))
		{
			ClipTriggers.Trigger trigger = new PluginClipRequests().accept(Map.of("title", title, "fileName", "wave_69"), 0);
			assertEquals("Plugin clip", trigger.title);
			assertEquals("plugin-wave_69", trigger.fileTag);
		}
	}

	@Test
	public void pathsAndExtensionsFallBackWithoutLosingTheTitle()
	{
		for (Object name : List.of(true, "../outside", "c:\\clips", "clip.e4d", "a".repeat(49)))
		{
			ClipTriggers.Trigger trigger = new PluginClipRequests().accept(Map.of("title", "  Jad’s last hit  ", "fileName", name), 0);
			assertEquals("Jad’s last hit", trigger.title);
			assertEquals("plugin", trigger.fileTag);
		}
	}
}
