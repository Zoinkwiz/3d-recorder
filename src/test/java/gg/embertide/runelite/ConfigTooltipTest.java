package gg.embertide.runelite;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.awt.Font;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import javax.swing.JLabel;
import javax.swing.JToolTip;
import javax.swing.SwingUtilities;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import org.junit.Test;

public class ConfigTooltipTest
{
	@Test
	public void visibleSettingsAndSectionsFitInANarrowTooltip() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			for (Field field : EmbertideConfig.class.getDeclaredFields())
			{
				ConfigSection section = field.getAnnotation(ConfigSection.class);
				if (section != null) checkTooltip(section.name(), section.description());
			}
			for (Method method : EmbertideConfig.class.getDeclaredMethods())
			{
				ConfigItem item = method.getAnnotation(ConfigItem.class);
				if (item == null || item.hidden() || method.getReturnType() == void.class) continue;
				checkTooltip(item.name(), item.description());
				// RuneLite shows warnings in a plain-text dialog, separately from the tooltip.
				assertFalse(item.name(), item.warning().contains("<br>"));
			}
		});
	}

	private static void checkTooltip(String name, String description)
	{
		assertFalse(name, description.isBlank());
		assertFalse(name, description.contains("\n"));
		// Match RuneLite ConfigPanel's HTML wrapper and measure the actual Swing layout.
		JToolTip tip = new JLabel(name).createToolTip();
		tip.setFont(new Font(Font.DIALOG, Font.PLAIN, 13));
		tip.setTipText("<html>" + name + ":<br>" + description + "</html>");
		int width = tip.getPreferredSize().width;
		assertTrue(name + " tooltip is " + width + " px wide", width > 0 && width <= 360);
	}
}
