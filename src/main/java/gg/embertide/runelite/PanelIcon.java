package gg.embertide.runelite;

import java.awt.BasicStroke;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import javax.swing.Icon;
import net.runelite.client.ui.ColorScheme;

/** RuneLite's font lacks even a solid recording dot. Draw at the display's scale. */
enum PanelIcon implements Icon
{
	RECORD(12), CUT(16), PLAY(12), MORE(24), LINK(15), PIN(14), DISMISS(20);

	private final int width;

	PanelIcon(int width) { this.width = width; }

	@Override
	public int getIconWidth() { return width; }

	@Override
	public int getIconHeight() { return 16; }

	@Override
	public void paintIcon(Component c, Graphics graphics, int x, int y)
	{
		Graphics2D g = (Graphics2D) graphics.create();
		g.translate(x, y);
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(c.isEnabled() ? c.getForeground() : ColorScheme.LIGHT_GRAY_COLOR);
		switch (this)
		{
			case DISMISS:
				g.drawLine(6, 4, 14, 12);
				g.drawLine(6, 12, 14, 4);
				break;
			case RECORD:
				g.setColor(RecordingLight.RED);
				g.fillOval(1, 3, 10, 10);
				break;
			case CUT:
				g.drawOval(1, 2, 4, 4);
				g.drawOval(1, 10, 4, 4);
				g.drawLine(5, 5, 14, 13);
				g.drawLine(5, 11, 14, 3);
				break;
			case PLAY:
				g.setColor(ColorScheme.BRAND_ORANGE);
				g.fillPolygon(new int[]{2, 11, 2}, new int[]{2, 8, 14}, 3);
				break;
			case PIN:
				g.setColor(ColorScheme.BRAND_ORANGE);
				g.rotate(Math.PI / 4, 7, 8);
				g.fillRoundRect(3, 1, 8, 2, 2, 2);
				g.fillPolygon(new int[]{5, 9, 9, 12, 2, 5}, new int[]{2, 2, 7, 10, 10, 7}, 6);
				g.drawLine(7, 10, 7, 15);
				break;
			case MORE:
				g.setColor(ColorScheme.LIGHT_GRAY_COLOR);
				for (int i = 5; i <= 17; i += 6) { g.fillOval(i, 7, 3, 3); }
				break;
			case LINK:
				g.setColor(ColorScheme.PROGRESS_COMPLETE_COLOR);
				g.rotate(-Math.PI / 4, 7, 8);
				g.drawRoundRect(0, 5, 8, 6, 6, 6);
				g.drawRoundRect(6, 5, 8, 6, 6, 6);
				break;
		}
		g.dispose();
	}
}
