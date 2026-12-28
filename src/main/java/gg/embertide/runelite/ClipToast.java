package gg.embertide.runelite;

import java.awt.*;
import java.util.function.LongSupplier;
import net.runelite.client.ui.overlay.*;

final class ClipToast extends Overlay {
	static final long SHOWN_NANOS = 4_000_000_000L;
	private static final Color GREEN = new Color(0x4C, 0xAF, 0x50);
	private static final Color AMBER = new Color(0xE0, 0x9A, 0x2B);
	private final LongSupplier nanos;
	private volatile String text;
	private volatile Color colour = Color.WHITE;
	private volatile long until;

	ClipToast(LongSupplier nanos) {
		this.nanos = nanos;
		setPosition(OverlayPosition.TOP_LEFT);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	void hold(String words) {
		text = words;
		colour = AMBER;
		until = Long.MAX_VALUE;
	}

	void notice(String words) { show(words, AMBER); }
	void success(String words) { show(words, GREEN); }
	void error(String words) { show(words, RecordingLight.RED); }

	private void show(String words, Color dot) {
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
		return shown == null ? null : RecordingLight.draw(g, shown, colour);
	}
}
