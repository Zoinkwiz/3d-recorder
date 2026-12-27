package gg.embertide.runelite.viewer;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Supplier;
import net.runelite.client.input.MouseListener;
import net.runelite.client.input.MouseWheelListener;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/** Draws completed frames over the game. Mouse gestures belong to whichever surface received the press. */
final class FloatingOverlay extends Overlay implements MouseListener, MouseWheelListener
{
	private static final int HEADER = 26, BAR = 32, GRIP = 16;
	private static final Color PANEL = new Color(27, 30, 37), EDGE = new Color(90, 96, 107);
	private static final Color GOLD = new Color(255, 182, 89), LABEL = new Color(228, 231, 237);
	private static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);
	private final Supplier<Dimension> canvas;
	private final Viewer viewer;
	private final Rectangle bounds = new Rectangle();
	private BufferedImage image;
	private long session;
	private boolean open, playing;
	private boolean creator, showHits;
	private List<ReplayHit.Marker> hits = List.of();
	private double elapsed, duration;
	private String timestamp = "", notice = "";
	private Point location, pointer, start;
	private Rectangle initial;
	private int width, pressed, clicks;
	private Action drag;
	private volatile ReplayCamera camera = ReplayCamera.HOME;

	private enum Action { MOVE, RESIZE, ORBIT, RESET, PLAY, SEEK, CLOSE, BLOCK }

	FloatingOverlay(Supplier<Dimension> canvas, Viewer viewer)
	{
		this.canvas = canvas;
		this.viewer = viewer;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
		setPriority(Overlay.PRIORITY_HIGHEST);
		setMovable(false);
	}

	ReplayCamera camera() { return camera; }

	synchronized long open()
	{
		close();
		open = true;
		camera = ReplayCamera.HOME;
		notice = "Loading replay…";
		return session;
	}

	synchronized void close()
	{
		session++;
		open = false;
		image = null;
		hits = List.of();
		bounds.setBounds(0, 0, 0, 0);
		drag = null;
	}

	synchronized void update(double time, double length, boolean running)
	{
		if ((int) time != (int) elapsed || duration != length || timestamp.isEmpty())
		{
			timestamp = WatchPanel.format(time) + " / " + WatchPanel.format(length);
		}
		elapsed = time;
		duration = length;
		playing = running;
	}

	synchronized void appearance(boolean creator, boolean showHits)
	{
		this.creator = creator;
		this.showHits = showHits;
	}

	synchronized BufferedImage display(long token, BufferedImage rendered, String message)
	{
		return display(token, rendered, message, List.of());
	}

	/** Swap only between paints. The renderer can reuse the returned buffer immediately. */
	synchronized BufferedImage display(long token, BufferedImage rendered, String message, List<ReplayHit.Marker> markers)
	{
		if (!open || token != session)
		{
			return null;
		}
		BufferedImage previous = image;
		image = rendered;
		hits = markers;
		notice = message;
		return previous;
	}

	private void layout()
	{
		Dimension size = canvas.get();
		int chrome = creator ? 0 : HEADER + BAR;
		int max = Math.min(size.width, (size.height - chrome) * 16 / 9);
		int w = Math.min(max, width > 0 ? width : Math.max(300, Math.min(640, size.width / 2)));
		if (w < 190)
		{
			bounds.setBounds(0, 0, 0, 0);
			return;
		}
		int h = w * 9 / 16 + chrome;
		int x = location == null ? 12 : location.x, y = location == null ? 40 : location.y;
		// Keep the scene in place when the title bar disappears for a screen capture.
		if (creator) y += HEADER;
		bounds.setBounds(Math.max(0, Math.min(size.width - w, x)), Math.max(0, Math.min(size.height - h, y)), w, h);
	}

	@Override
	public synchronized Dimension render(Graphics2D graphics)
	{
		if (!open)
		{
			return null;
		}
		layout();
		if (bounds.isEmpty())
		{
			return null;
		}
		// RuneLite translates the graphics to the overlay's previous location.
		Graphics2D g = (Graphics2D) graphics.create(bounds.x - getBounds().x, bounds.y - getBounds().y, bounds.width, bounds.height);
		try
		{
			paint(g);
		}
		finally
		{
			g.dispose();
		}
		getBounds().setLocation(bounds.x, bounds.y);
		return bounds.getSize();
	}

	private void paint(Graphics2D g)
	{
		int w = bounds.width, h = bounds.height;
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setFont(FONT);
		g.setColor(PANEL);
		g.fillRect(0, 0, w, h);
		if (image != null)
		{
			int top = creator ? 0 : HEADER;
			int height = creator ? h : h - BAR - HEADER;
			g.drawImage(image, 0, top, w, height, null);
			if (!creator && showHits && !hits.isEmpty())
			{
				Graphics2D scene = (Graphics2D) g.create(0, top, w, height);
				try
				{
					for (int i = hits.size() - 1; i >= 0; i--) hits.get(i).paint(scene, w, height);
				}
				finally { scene.dispose(); }
			}
		}
		if (creator) return;
		if (!notice.isEmpty())
		{
			g.setColor(LABEL);
			g.drawString(notice, Math.max(8, (w - g.getFontMetrics().stringWidth(notice)) / 2), h / 2);
		}
		g.setColor(EDGE);
		g.drawRect(0, 0, w - 1, h - 1);
		g.setColor(GOLD);
		g.drawString("REPLAY", 10, 18);
		g.setColor(LABEL);
		if (w >= 330)
		{
			g.drawString(timestamp, 74, 18);
		}
		g.setColor(hover(Action.RESET) ? GOLD : LABEL);
		g.drawString("Reset view", w - 109, 18);
		g.setColor(hover(Action.CLOSE) ? GOLD : LABEL);
		g.drawLine(w - 18, 9, w - 10, 17);
		g.drawLine(w - 18, 17, w - 10, 9);
		int middle = h - BAR / 2;
		g.setColor(hover(Action.PLAY) ? GOLD : LABEL);
		if (playing)
		{
			g.fillRect(13, middle - 6, 4, 12);
			g.fillRect(20, middle - 6, 4, 12);
		}
		else
		{
			g.fillPolygon(new int[]{14, 14, 25}, new int[]{middle - 7, middle + 7, middle}, 3);
		}
		int length = w - 65;
		int progress = duration == 0 ? 0 : (int) Math.round(length * elapsed / duration);
		g.setColor(EDGE);
		g.fillRoundRect(40, middle - 2, length, 4, 4, 4);
		g.setColor(GOLD);
		g.fillRoundRect(40, middle - 2, progress, 4, 4, 4);
		g.fillOval(35 + progress, middle - 5, 10, 10);
		g.setColor(hover(Action.RESIZE) ? GOLD : EDGE);
		g.drawLine(w - 14, h - 4, w - 4, h - 14);
		g.drawLine(w - 8, h - 4, w - 4, h - 8);
	}

	private boolean hover(Action target)
	{
		return pointer != null && hit(pointer) == target;
	}

	private Action hit(Point p)
	{
		if (!open || !bounds.contains(p))
		{
			return null;
		}
		int x = p.x - bounds.x, y = p.y - bounds.y;
		if (creator) return Action.ORBIT;
		if (y < HEADER)
		{
			return x >= bounds.width - 28 ? Action.CLOSE : x >= bounds.width - 118 ? Action.RESET : Action.MOVE;
		}
		if (y >= bounds.height - BAR)
		{
			if (x >= bounds.width - GRIP && y >= bounds.height - GRIP)
			{
				return Action.RESIZE;
			}
			return x < 34 ? Action.PLAY : Action.SEEK;
		}
		return Action.ORBIT;
	}

	private void scrub(Point p)
	{
		double fraction = (p.x - bounds.x - 40.0) / (bounds.width - 65);
		viewer.scrub(Math.max(0, Math.min(1, fraction)) * duration);
	}

	@Override
	public synchronized MouseEvent mousePressed(MouseEvent event)
	{
		int button = event.getButton();
		int mask = 1 << button;
		clicks &= ~mask;
		if (pressed == button)
		{
			// A release outside the client can be lost.
			pressed = 0;
			drag = null;
		}
		pointer = event.getPoint();
		Action action = hit(pointer);
		if (action == null)
		{
			return event;
		}
		event.consume();
		clicks |= mask;
		if (pressed == 0)
		{
			pressed = button;
			start = pointer;
			initial = new Rectangle(bounds);
			drag = button == MouseEvent.BUTTON1 ? action : button == MouseEvent.BUTTON2 && action == Action.ORBIT ? Action.ORBIT : Action.BLOCK;
			if (event.isAltDown() && button == MouseEvent.BUTTON1)
			{
				drag = Action.MOVE;
			}
			if (drag == Action.SEEK)
			{
				scrub(pointer);
			}
		}
		return event;
	}

	@Override
	public synchronized MouseEvent mouseDragged(MouseEvent event)
	{
		Point last = pointer;
		pointer = event.getPoint();
		if (pressed == 0)
		{
			return event;
		}
		event.consume();
		if (drag == null || bounds.isEmpty())
		{
			return event;
		}
		int dx = pointer.x - start.x, dy = pointer.y - start.y;
		switch (drag)
		{
			case MOVE:
				location = new Point(initial.x + dx, initial.y + dy - (creator ? HEADER : 0));
				break;
			case RESIZE:
				width = Math.max(240, initial.width + (Math.abs(dx) >= Math.abs(dy) ? dx : dy * 16 / 9));
				location = initial.getLocation();
				break;
			case SEEK:
				scrub(pointer);
				break;
			case ORBIT:
				if (last != null)
				{
					float scale = (float) ReplayRaster.WIDTH / bounds.width;
					camera = camera.drag((pointer.x - last.x) * scale, (pointer.y - last.y) * scale, event.isShiftDown());
				}
				break;
			default:
				break;
		}
		return event;
	}

	@Override
	public synchronized MouseEvent mouseReleased(MouseEvent event)
	{
		pointer = event.getPoint();
		if ((clicks & (1 << event.getButton())) != 0)
		{
			event.consume();
		}
		if (pressed == event.getButton())
		{
			pressed = 0;
			Action released = drag;
			drag = null;
			if (released != null && released == hit(pointer))
			{
				switch (released)
				{
					case PLAY: viewer.toggle(); break;
					case RESET: camera = ReplayCamera.HOME; break;
					case CLOSE: viewer.clear(); break;
					default: break;
				}
			}
		}
		return event;
	}

	@Override
	public synchronized MouseEvent mouseClicked(MouseEvent event)
	{
		int mask = 1 << event.getButton();
		if ((clicks & mask) != 0)
		{
			event.consume();
			clicks &= ~mask;
			if (creator && event.getButton() == MouseEvent.BUTTON1 && event.getClickCount() == 2 && hit(event.getPoint()) == Action.ORBIT)
			{
				viewer.creator(false);
			}
			if (event.getButton() == MouseEvent.BUTTON2 && event.getClickCount() == 2 && hit(event.getPoint()) == Action.ORBIT)
			{
				camera = ReplayCamera.HOME;
			}
		}
		return event;
	}

	@Override
	public synchronized MouseWheelEvent mouseWheelMoved(MouseWheelEvent event)
	{
		Action action = hit(event.getPoint());
		if (action != null)
		{
			event.consume();
			if (action == Action.ORBIT)
			{
				camera = camera.zoom(event.getWheelRotation());
			}
		}
		return event;
	}

	@Override public synchronized MouseEvent mouseMoved(MouseEvent e) { pointer = e.getPoint(); return e; }
	@Override public MouseEvent mouseEntered(MouseEvent e) { return mouseMoved(e); }
	@Override public synchronized MouseEvent mouseExited(MouseEvent e) { pointer = null; return e; }
}
