package gg.embertide.runelite;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import net.runelite.api.Client;
import org.junit.Test;

public class RecordingHeaderTest
{
	@Test
	public void headerDescriptionsReflectCaptureLimitsAndOptionalData()
	{
		var config = mock(EmbertideConfig.class);
		when(config.fightNames()).thenReturn("");
		when(config.captureRadius()).thenReturn(12);
		var capture = new OsrsCapture(mock(Client.class), null, config, "osrs:surface", "Me", 301, "series", 1, new HashMap<>(), 600);
		for (boolean enabled : new boolean[]{false, true})
		{
			when(config.recordInterface()).thenReturn(enabled);
			when(config.recordClicks()).thenReturn(enabled);
			var header = capture.header();
			var osrs = header.getAsJsonObject("osrs");
			String description = header.getAsJsonObject("session").get("description").getAsString();
			assertTrue(description.contains("within 12 tiles"));
			assertTrue(description.contains("at most " + OsrsCapture.MAX_CELLS + "."));
			assertTrue(osrs.get("records").getAsString().contains("column of " + GroundRows.SIZE + " per scene column"));
			assertEquals(enabled, description.contains("see osrs.interface"));
			assertEquals(enabled, osrs.has("interface"));
			assertEquals(enabled, osrs.has("clicks"));
			if (enabled)
			{
				String ui = osrs.get("interface").getAsString();
				assertTrue(ui.contains(WidgetRows.MAX_DYNAMIC + " script-made children"));
				assertTrue(ui.contains(WidgetRows.PER_ROW + " components a row"));
				assertTrue(ui.contains("Never written: the bank PIN"));
				assertTrue(osrs.get("clicks").getAsString().contains("at most " + OsrsCapture.MAX_EVENTS + " a part"));
			}
			assertFalse(header.toString().contains("%s"));
		}
	}
}
