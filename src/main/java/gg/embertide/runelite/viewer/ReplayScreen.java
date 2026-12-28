package gg.embertide.runelite.viewer;

import com.google.gson.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.geom.Point2D;
import java.util.*;
import java.util.List;
import lombok.RequiredArgsConstructor;
import net.runelite.client.game.*;
import static gg.embertide.runelite.viewer.Recording.*;
import static gg.embertide.runelite.viewer.ReplayWorldEffects.integer;
import static java.lang.Math.max;
import static java.lang.Math.min;
import static java.lang.Math.round;

// Local replay only. Canvas coordinates belong to the recording, even after a resize or a seek.
final class ReplayScreen {
	private static final int CLOSED = -2, INVENTORY_TAB = 3, EQUIPMENT_TAB = 4;
	private static final int[] FIXED = {765, 503, 0};

	@RequiredArgsConstructor
	static final class Key<T> implements Timed {
		final double t;
		final T value;
		public double time() { return t; }
	}

	private final List<Key<int[]>> inventory = new ArrayList<>(), equipment = new ArrayList<>();
	private final List<Key<int[]>> canvases = new ArrayList<>();
	private final List<Key<Point2D.Double>> clicks = new ArrayList<>();
	private final List<Variant> panels = new ArrayList<>(), changes = new ArrayList<>();
	private final ReplayWidgets widgets = new ReplayWidgets();
	private int viewportW, viewportH;
	private int lastChange = -1;
	private BufferedImage layer;
	private final Set<BufferedImage> observed = Collections.newSetFromMap(new WeakHashMap<>());
	private volatile boolean dirty;
	private long retryAt;
	private int retries;

	boolean hasInterface() { return !inventory.isEmpty() || !equipment.isEmpty() || widgets.present(); }
	boolean hasClicks() { return !clicks.isEmpty(); }

	static JsonArray array(JsonElement e) { return e != null && e.isJsonArray() ? e.getAsJsonArray() : null; }

	static boolean flag(JsonObject p, String name) {
		var value = p.get(name);
		return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
	}

	private static int[] size(JsonObject p) {
		var a = array(p.get("canvas"));
		if (a == null || a.size() != 2) return null;
		int w = integer(a.get(0), 16384), h = integer(a.get(1), 16384);
		return w > 0 && h > 0 ? new int[]{w, h, flag(p, "rel") ? 1 : 0} : null;
	}

	void read(String type, double time, JsonObject p) {
		switch (type) {
			case "osrs.camera":
				var camera = array(p.get("camera"));
				if (camera != null && camera.size() >= 8) {
					viewportW = integer(camera.get(6), 16384);
					viewportH = integer(camera.get(7), 16384);
				}
				return;
			case "osrs.click":
				click(time, p);
				return;
			case "osrs.inventory":
				if (!slots(inventory, time, array(p.get("items")), 28)) return;
				break;
			case "osrs.equipment":
				if (!slots(equipment, time, array(p.get("slots")), 14)) return;
				break;
			case "osrs.interface":
				panels.add(new Variant(time, flag(p, "closed") ? CLOSED : integer(p.get("panel"), 255)));
				break;
			case "osrs.widgets":
				if (p.has("canvas")) {
					var canvas = size(p);
					if (canvas == null) return;
					canvases.add(new Key<>(time, canvas));
				} else if (!widgets.read(time, p)) return;
				break;
			default: return;
		}
		if (changes.isEmpty() || changes.get(changes.size() - 1).t != time) changes.add(new Variant(time, 0));
	}

	private static boolean slots(List<Key<int[]>> track, double time, JsonArray slots, int count) {
		if (slots == null || slots.size() != count || track.size() >= 12000) return false;
		int[] result = new int[count*2];
		for (int i = 0; i < count; i++) {
			var slot = array(slots.get(i));
			if (slot == null || slot.size() != 2) return false;
			var id = slot.get(0);
			result[2*i] = integer(id, 65535);
			result[2*i + 1] = integer(slot.get(1), Integer.MAX_VALUE);
			if (result[2*i + 1] < 0 || result[2*i] < 0
				&& !(id.isJsonPrimitive() && id.getAsJsonPrimitive().isNumber() && id.getAsDouble() == -1)) return false;
		}
		track.add(new Key<>(time, result));
		return true;
	}

	private void click(double time, JsonObject p) {
		if (clicks.size() >= 20000) return;
		var xy = array(p.get("at"));
		if (xy == null || xy.size() != 2) return;
		int x = integer(xy.get(0), 16383), y = integer(xy.get(1), 16383);
		if (x < 0 || y < 0) return;
		var canvas = size(p);
		if (canvas == null && !canvases.isEmpty()) canvas = canvases.get(canvases.size() - 1).value;
		// Older clicks-only files have a camera viewport. Fixed mode has a smaller 512 by 334 viewport.
		int w = canvas != null ? canvas[0] : max(FIXED[0], viewportW);
		int h = canvas != null ? canvas[1] : max(FIXED[1], viewportH);
		if (x < w && y < h) clicks.add(new Key<>(time, new Point2D.Double((double) x/w, (double) y/h)));
	}

	void paint(Graphics2D g, int width, int height, double time, boolean showInterface, boolean showClicks,
		ItemManager items, SpriteManager sprites) {
		var panel = at(panels, time);
		int index = showInterface && (panel == null || panel.id != CLOSED) ? floor(changes, time) : -1;
		if (index >= 0 && hasInterface()) paintInterface(g, width, height, time, index, items, sprites);
		if (showClicks) paintClicks(g, width, height, time);
	}

	private void paintInterface(Graphics2D g, int width, int height, double time, int index, ItemManager items, SpriteManager sprites) {
		int w = min(width, 1280), h = min(height, 720);
		if (layer == null || layer.getWidth() != w || layer.getHeight() != h) {
			layer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
			dirty = true;
		}
		if (lastChange != index || dirty || retryAt != 0 && System.nanoTime() >= retryAt) {
			if (lastChange != index) retries = 0;
			retryAt = 0;
			dirty = false;
			lastChange = index;
			Graphics2D drawing = layer.createGraphics();
			try {
				drawing.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				drawing.setBackground(new Color(0, true));
				drawing.clearRect(0, 0, w, h);
				var canvas = at(canvases, time);
				int[] size = canvas == null ? FIXED : canvas.value;
				drawing.scale((double) w/size[0], (double) h/size[1]);
				drawing.setClip(0, 0, size[0], size[1]);
				var art = new Art(items, sprites);
				if (!widgets.paint(drawing, time, size[2] == 1, art)) side(drawing, time, size, art);
				if (art.missing && ++retries <= 3) retryAt = System.nanoTime() + 250_000_000L;
			} finally { drawing.dispose(); }
		}
		g.drawImage(layer, 0, 0, width, height, null);
	}

	private void paintClicks(Graphics2D g, int width, int height, double time) {
		int last = floor(clicks, time);
		for (int i = last; i >= 0 && i > last - 8; i--) {
			var click = clicks.get(i);
			double age = time - click.t;
			if (time >= click.t + .4) break;
			int x = (int) round(click.value.x*width), y = (int) round(click.value.y*height);
			int radius = 5 + (int) (age*16);
			g.setStroke(new BasicStroke(4));
			g.setColor(Color.BLACK);
			g.drawOval(x - radius, y - radius, radius*2, radius*2);
			g.setStroke(new BasicStroke(2));
			g.setColor(new Color(255, 200, 65));
			g.drawOval(x - radius, y - radius, radius*2, radius*2);
			g.fillOval(x - 2, y - 2, 4, 4);
		}
	}

	// Earlier recordings carry only the side tab and its slots.
	private void side(Graphics2D g, double time, int[] size, Art art) {
		var tab = at(panels, time);
		int panel = tab != null ? tab.id : at(inventory, time) != null ? INVENTORY_TAB : EQUIPMENT_TAB;
		var slots = panel == INVENTORY_TAB ? at(inventory, time) : panel == EQUIPMENT_TAB ? at(equipment, time) : null;
		if (slots == null) return;
		int x = size[0] - 200, y = size[1] - 296;
		g.setColor(new Color(43, 37, 31, 230));
		g.fillRoundRect(x, y, 194, 288, 12, 12);
		g.setColor(new Color(255, 200, 92));
		g.drawString(panel == INVENTORY_TAB ? "Inventory" : "Equipment", x + 14, y + 20);
		for (int i = 0; i < slots.value.length/2; i++) {
			int left = x + 16 + i%4*42, top = y + 30 + i/4*36;
			g.setColor(new Color(92, 80, 65));
			g.fillRoundRect(left, top, 36, 32, 5, 5);
			int item = slots.value[i*2];
			if (item < 0) continue;
			int count = slots.value[i*2 + 1];
			var image = art.item(item, count, count > 1);
			if (image != null) g.drawImage(image, left, top, 36, 32, null);
			else {
				g.setColor(Color.WHITE);
				g.drawString(String.valueOf(item), left + 1, top + 19);
			}
		}
	}

	@RequiredArgsConstructor
	final class Art {
		final ItemManager items;
		final SpriteManager sprites;
		private int requests;
		private boolean missing;

		BufferedImage item(int id, int count, boolean numbers) {
			if (items == null || id < 0 || id > 65535 || ++requests > 1024) return null;
			try {
				var icon = items.getImage(id, max(1, count), numbers);
				missing |= icon == null;
				if (icon != null && observed.add(icon)) icon.onLoaded(() -> dirty = true);
				return icon;
			} catch (RuntimeException unavailable) { return null; }
		}

		BufferedImage sprite(int id) {
			if (sprites == null || id < 0 || id > 65535 || ++requests > 1024) return null;
			try {
				var image = sprites.getSprite(id, 0);
				missing |= image == null;
				return image;
			} catch (RuntimeException unavailable) { return null; }
		}
	}
}
