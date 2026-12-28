package gg.embertide.runelite;

import java.awt.*;
import java.util.function.LongSupplier;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.*;

final class ClipToast extends Overlay {
	static final long SHOWN_NANOS = 4_000_000_000L;
	static final Color GREEN = new Color(0x4C, 0xAF, 0x50);
	static final Color AMBER = new Color(0xE0, 0x9A, 0x2B);
	private final LongSupplier nanos;
	private volatile String text;
	private volatile Color colour = Color.WHITE;
	private volatile long until;

	ClipToast(LongSupplier nanos) {
		this.nanos = nanos;
		setPosition(OverlayPosition.TOP_LEFT);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	void hold(String words, Color dot) {
		text = words;
		colour = dot;
		until = Long.MAX_VALUE;
	}

	void show(String words, Color dot) {
		text = words;
		colour = dot;
		until = nanos.getAsLong() + SHOWN_NANOS;
	}

	String text() {
		String shown = text;
		return shown != null && nanos.getAsLong() < until ? shown : null;
	}

	@Override
	public Dimension render(Graphics2D g) {
		String shown = text();
		if (shown == null) return null;
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setFont(FontManager.getRunescapeSmallFont());
		var metrics = g.getFontMetrics();
		int dot = 8;
		int height = Math.max(dot, metrics.getAscent()) + 4;
		int textX = dot + 5;
		int width = textX + metrics.stringWidth(shown) + 2;
		g.setColor(new Color(0, 0, 0, 140));
		g.fillRoundRect(0, 0, width + 4, height, 6, 6);
		g.setColor(colour);
		g.fillOval(3, (height - dot)/2, dot, dot);
		int baseline = (height + metrics.getAscent())/2 - 1;
		g.setColor(Color.BLACK);
		g.drawString(shown, textX + 3, baseline + 1);
		g.setColor(Color.WHITE);
		g.drawString(shown, textX + 2, baseline);
		return new Dimension(width + 4, height);
	}
}
