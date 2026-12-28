package gg.embertide.runelite.viewer;

import com.google.gson.*;
import gg.embertide.runelite.viewer.ReplayScreen.Art;
import java.awt.*;
import java.util.*;
import java.util.List;
import lombok.RequiredArgsConstructor;
import static gg.embertide.runelite.viewer.Recording.at;
import static gg.embertide.runelite.viewer.ReplayScreen.*;
import static gg.embertide.runelite.viewer.ReplayWorldEffects.integer;
import static net.runelite.api.widgets.WidgetType.*;

// Index whole groups and component deltas while reading. Seeking never replays the file on the client thread.
final class ReplayWidgets {
	private final Map<Integer, List<Key<Group>>> groups = new TreeMap<>();
	private int rows, changes, entries;
	private double exhausted = Double.POSITIVE_INFINITY;
	private boolean present;

	boolean present() { return present; }

	@RequiredArgsConstructor
	private static final class Group {
		final int id, mount;
		final boolean noText;
		final Map<Integer, List<Key<Component>>> tracks = new TreeMap<>();
	}

	boolean read(double time, JsonObject p) {
		int id = integer(p.get("group"), 32767);
		if (id < 0 || time >= exhausted) return false;
		if (++rows > 25000 || groups.size() >= 512 && !groups.containsKey(id)) {
			exhausted = time;
			return true;
		}
		var history = groups.computeIfAbsent(id, ignored -> new ArrayList<>());
		if (flag(p, "closed") || flag(p, "withheld")) {
			history.add(new Key<>(time, null));
			return true;
		}
		if (flag(p, "whole")) {
			var group = new Group(id, integer(p.get("parent"), Integer.MAX_VALUE), flag(p, "no_text"));
			history.add(new Key<>(time, group));
		}
		if (history.isEmpty()) return false;
		var group = history.get(history.size() - 1).value;
		var updates = array(p.get("c"));
		if (group == null || updates == null || updates.size() > 256) return true;
		for (var update : updates) {
			if (++changes > 150000) { exhausted = time; break; }
			if (!update.isJsonObject()) continue;
			var data = update.getAsJsonObject();
			int k = integer(data.get("k"), 1499), d = integer(data.get("d"), 4094);
			if (k < 0 || data.has("d") && d < 0) continue;
			int key = (k << 12) | (d + 1);
			var track = group.tracks.get(key);
			var old = track == null ? null : track.get(track.size() - 1).value;
			if (flag(data, "gone")) {
				if (old != null) track.add(new Key<>(time, null));
				continue;
			}
			if (data.has("type")) old = null;
			if (old == null && integer(data.get("type"), 63) < 0) continue;
			if (track == null) {
				if (group.tracks.size() >= 4096 || entries >= 50000) { exhausted = time; break; }
				entries++;
				group.tracks.put(key, track = new ArrayList<>());
			}
			var c = new Component(old == null ? Component.EMPTY : old, data, k, d, group.noText);
			track.add(new Key<>(time, c));
			if (c.visible()) present = true;
		}
		return true;
	}

	private static int number(JsonElement e, int fallback) {
		if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return fallback;
		double n = e.getAsDouble();
		return n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE && Math.rint(n) == n ? (int) n : fallback;
	}

	private static int[] tuple(JsonElement e, int[] old) {
		var a = array(e);
		if (a == null || a.size() != old.length) return old;
		int[] result = new int[old.length];
		for (int i = 0; i < result.length; i++) result[i] = number(a.get(i), old[i]);
		return result;
	}

	private static boolean bit(JsonObject p, String name, boolean old) {
		return p.has(name) ? flag(p, name) : old;
	}

	private static final class Component {
		static final Component EMPTY = new Component();
		int k, parent = -1, type, color, alpha, sprite = -1;
		boolean dynamic, hidden, filled, tile, shadow;
		String text = "";
		int[] box, scroll, item, flip, align;

		private Component() {
			box = new int[4];
			scroll = flip = new int[2];
			item = new int[]{-1, 0, 0};
			align = new int[3];
		}

		Component(Component old, JsonObject p, int index, int child, boolean noText) {
			k = index;
			dynamic = child >= 0;
			parent = dynamic ? k : number(p.get("parent"), old.parent);
			if (!dynamic && parent == k) parent = -1;
			type = number(p.get("type"), old.type);
			hidden = bit(p, "hidden", old.hidden);
			filled = bit(p, "filled", old.filled);
			tile = bit(p, "tile", old.tile);
			shadow = bit(p, "shadow", old.shadow);
			color = number(p.get("color"), old.color);
			alpha = number(p.get("alpha"), old.alpha) & 255;
			sprite = number(p.get("sprite"), old.sprite);
			box = tuple(p.get("at"), old.box);
			scroll = tuple(p.get("scroll"), old.scroll);
			item = tuple(p.get("item"), old.item);
			flip = tuple(p.get("flip"), old.flip);
			align = tuple(p.get("align"), old.align);
			var words = p.get("text");
			if (!noText && words != null && words.isJsonPrimitive() && words.getAsJsonPrimitive().isString()) {
				var s = words.getAsString();
				if (s.length() <= 160) text = s.replaceAll("<[^>]*>", "");
			} else text = old.text;
		}

		boolean visible() {
			if (hidden || alpha == 255) return false;
			if (type == RECTANGLE || type == LINE) return true;
			if (type == TEXT || type == IF1_TOOLTIP) return !text.isEmpty();
			if (item[0] >= 0) return type == GRAPHIC || type == MODEL;
			// Skip the masks used for the live minimap and compass.
			return type == GRAPHIC && sprite >= 0 && sprite != 1178 && sprite != 1179 && sprite != 1183 && sprite != 1184;
		}

		boolean draw(Graphics2D g, Art art) {
			int w = box[2], h = box[3];
			if (alpha > 0) g.setComposite(AlphaComposite.SrcOver.derive((255 - alpha)/255f));
			g.setColor(new Color(color));
			if (type == RECTANGLE) {
				if (filled) g.fillRect(0, 0, w, h);
				else g.drawRect(0, 0, w - 1, h - 1);
			} else if (type == LINE) {
				g.drawLine(0, 0, w, h);
			} else if ((type == TEXT || type == IF1_TOOLTIP) && !text.isEmpty()) {
				var metrics = g.getFontMetrics();
				int x = align[0] == 0 ? 0 : (w - metrics.stringWidth(text))/(align[0] == 1 ? 2 : 1);
				int y = metrics.getAscent() + (align[1] == 0 ? 0 : (h - metrics.getHeight())/(align[1] == 1 ? 2 : 1));
				if (shadow) {
					g.setColor(Color.BLACK);
					g.drawString(text, x + 1, y + 1);
					g.setColor(new Color(color));
				}
				g.drawString(text, x, y);
			} else {
				var image = item[0] >= 0 ? art.item(item[0], item[1], item[2] != 0) : art.sprite(sprite);
				if (image == null) return false;
				if (flip[0] == 1) { g.translate(w, 0); g.scale(-1, 1); }
				if (flip[1] == 1) { g.translate(0, h); g.scale(1, -1); }
				if (tile && item[0] < 0) {
					g.setPaint(new TexturePaint(image, new Rectangle(0, 0, image.getWidth(), image.getHeight())));
					g.fillRect(0, 0, w, h);
				} else g.drawImage(image, 0, 0, w, h, null);
			}
			return true;
		}
	}

	boolean paint(Graphics2D g, double time, boolean relative, Art art) {
		if (time >= exhausted) return false;
		var clip = g.getClipBounds();
		var frame = new Frame(time, relative, art, 12L*clip.width*clip.height);
		for (var history : groups.values()) {
			var current = at(history, time);
			if (current == null || current.value == null) continue;
			var group = current.value;
			frame.mounts.computeIfAbsent(group.mount, ignored -> new ArrayList<>()).add(group);
		}
		frame.draw(g, -1, 0, 0, 0);
		return frame.drawn;
	}

	@RequiredArgsConstructor
	private static final class Frame {
		final double time;
		final boolean relative;
		final Art art;
		final Map<Integer, List<Group>> mounts = new HashMap<>();
		final long areaLimit;
		long area;
		int visited, painted;
		boolean drawn;

		void draw(Graphics2D g, int mount, int x, int y, int depth) {
			if (depth > 40) return;
			var groups = mounts.remove(mount);
			if (groups == null) return;
			for (var group : groups) {
				Map<Integer, List<Component>> children = new HashMap<>();
				for (var track : group.tracks.values()) {
					if (++visited > 16000) return;
					var key = at(track, time);
					if (key == null || key.value == null || key.value.hidden) continue;
					children.computeIfAbsent(key.value.parent, ignored -> new ArrayList<>()).add(key.value);
				}
				// Static children, script children, then groups mounted in the layer.
				for (var list : children.values()) list.sort(Comparator.comparing(c -> c.dynamic));
				parts(g, children, group.id, -1, x, y, depth);
			}
		}

		void parts(Graphics2D g, Map<Integer, List<Component>> children, int group, int parent, int left, int top, int depth) {
			if (depth > 40) return;
			var list = children.remove(parent);
			if (list == null) return;
			for (var c : list) {
				int[] box = c.box;
				int x = box[0] + (relative ? left : 0), y = box[1] + (relative ? top : 0);
				int w = box[2], h = box[3];
				if (w <= 0 || h <= 0 || w > 16384 || h > 16384 || x <= -w || y <= -h || x > 16384 || y > 16384
					|| !g.hitClip(x, y, w, h)) continue;
				if (c.type == LAYER && !c.dynamic) {
					var clipped = (Graphics2D) g.create();
					try {
						clipped.clipRect(x, y, w, h);
						parts(clipped, children, group, c.k, x - c.scroll[0], y - c.scroll[1], depth + 1);
						draw(clipped, group << 16 | c.k, x, y, depth + 1);
					} finally { clipped.dispose(); }
				} else if (c.visible() && ++painted <= 2048) {
					if ((area += (long) w*h) > areaLimit) return;
					var local = (Graphics2D) g.create(x, y, w, h);
					try { drawn |= c.draw(local, art); }
					finally { local.dispose(); }
				}
			}
		}
	}
}
