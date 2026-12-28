package gg.embertide.runelite;

import java.awt.*;
import java.util.function.*;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.*;

final class RecordingLight extends Overlay {
	static final Color RED = new Color(0xE5, 0x2B, 0x2B);
	private final BooleanSupplier shown;
	private final Supplier<String> label;

	RecordingLight(BooleanSupplier shown, Supplier<String> label) {
		this.shown = shown;
		this.label = label;
		setPosition(OverlayPosition.TOP_LEFT);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	@Override
	public Dimension render(Graphics2D g) {
		return shown.getAsBoolean() ? draw(g, label.get(), RED) : null;
	}

	static Dimension draw(Graphics2D g, String text, Color dotColor) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setFont(FontManager.getRunescapeSmallFont());
		var metrics = g.getFontMetrics();
		int dot = 8;
		int height = Math.max(dot, metrics.getAscent()) + 4;
		int textX = dot + 5;
		int width = textX + metrics.stringWidth(text) + 2;
		g.setColor(new Color(0, 0, 0, 140));
		g.fillRoundRect(0, 0, width + 4, height, 6, 6);
		g.setColor(dotColor);
		g.fillOval(3, (height - dot)/2, dot, dot);
		int baseline = (height + metrics.getAscent())/2 - 1;
		g.setColor(Color.BLACK);
		g.drawString(text, textX + 3, baseline + 1);
		g.setColor(Color.WHITE);
		g.drawString(text, textX + 2, baseline);
		return new Dimension(width + 4, height);
	}
}
