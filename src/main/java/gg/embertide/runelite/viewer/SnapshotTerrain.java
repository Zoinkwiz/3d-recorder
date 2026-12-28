package gg.embertide.runelite.viewer;

import java.util.*;
import java.util.function.IntFunction;
import static gg.embertide.runelite.SceneMapper.OVERLAY;
import static gg.embertide.runelite.SceneMapper.UNDERLAY;
import static java.lang.Math.*;

final class SnapshotTerrain {
	static final int BLEND = 5;

	private SnapshotTerrain() { }

	static boolean names(String material) {
		return (material.startsWith(UNDERLAY) || material.startsWith(OVERLAY)) && !material.endsWith(":0");
	}

	static int build(Recording.Scene scene, IntFunction<Definitions.UnderlayDef> underlays, IntFunction<Definitions.OverlayDef> overlays) {
		Terrain terrain = scene.terrain;
		if (terrain.sampled || terrain.recorded() || scene.ground.isEmpty()) return 0;
		terrain.sampled = true;

		Map<Long, int[]> cells = new HashMap<>();
		for (var g : scene.ground.values()) {
			if (!names(g.material)) continue;
			boolean overlay = g.material.startsWith(OVERLAY);
			int stored = Integer.parseInt(g.material.substring(g.material.lastIndexOf(':') + 1));
			cells.put(key(g.plane, g.x, g.y), new int[]{overlay ? 1 : 0, stored - 1, (int) -round(g.height)});
		}
		for (var e : cells.entrySet()) {
			int plane = plane(e.getKey()), x = x(e.getKey()), y = y(e.getKey());
			for (int c = 0; c < 4; c++) corner(terrain, cells, plane, x + (c == 1 || c == 2 ? 1 : 0), y + (c >= 2 ? 1 : 0));
		}
		int added = 0;
		for (var e : cells.entrySet()) {
			int plane = plane(e.getKey()), x = x(e.getKey()), y = y(e.getKey());
			var cell = e.getValue();
			int hsl, texture = -1;
			if (cell[0] == 1) {
				var d = overlays.apply(cell[1]);
				if (d == null || d.hidden()) continue;
				texture = d.texture;
				hsl = texture >= 0 ? -1 : packHsl(d.hue, d.saturation, d.lightness);
			} else {
				hsl = blendedUnderlay(cells, underlays, plane, x, y);
				if (hsl == Integer.MIN_VALUE) continue;
			}
			int[] entry = {0, 0, 0, 0, 0, texture};
			for (int c = 0; c < 4; c++) {
				entry[1 + c] = shade(hsl, light(terrain, plane, x + (c == 1 || c == 2 ? 1 : 0), y + (c >= 2 ? 1 : 0)));
			}
			terrain.tile(plane, x, y, entry);
			added++;
		}
		return added;
	}

	private static void corner(Terrain terrain, Map<Long, int[]> cells, int plane, int x, int y) {
		if (Double.isFinite(terrain.height(x, y, plane))) return;
		var own = cells.get(key(plane, x, y));
		if (own != null) {
			terrain.corner(plane, x, y, own[2]);
			return;
		}
		int sum = 0, n = 0;
		for (int dx = -1; dx <= 0; dx++) {
			for (int dy = -1; dy <= 0; dy++) {
				var c = cells.get(key(plane, x + dx, y + dy));
				if (c != null) {
					sum += c[2];
					n++;
				}
			}
		}
		if (n > 0) terrain.corner(plane, x, y, round(sum/(float) n));
	}

	private static int blendedUnderlay(Map<Long, int[]> cells, IntFunction<Definitions.UnderlayDef> underlays, int plane, int x, int y) {
		long hue = 0, multiplier = 0, saturation = 0, lightness = 0;
		int count = 0;
		for (int dx = -BLEND; dx <= BLEND; dx++) {
			for (int dy = -BLEND; dy <= BLEND; dy++) {
				var c = cells.get(key(plane, x + dx, y + dy));
				if (c == null || c[0] != 0) continue;
				var d = underlays.apply(c[1]);
				if (d == null) continue;
				hue += d.hue;
				multiplier += d.hueMultiplier;
				saturation += d.saturation;
				lightness += d.lightness;
				count++;
			}
		}
		if (count == 0 || multiplier == 0 || underlays.apply(cells.get(key(plane, x, y))[1]) == null) return Integer.MIN_VALUE;
		return packHsl((int) (hue*256/multiplier), (int) (saturation/count), (int) (lightness/count));
	}

	static int light(Terrain terrain, int plane, int x, int y) {
		int here = raw(terrain, plane, x, y, 0);
		int dx = raw(terrain, plane, x + 1, y, here) - raw(terrain, plane, x - 1, y, here);
		int dy = raw(terrain, plane, x, y + 1, here) - raw(terrain, plane, x, y - 1, here);
		int length = (int) sqrt(dx*dx + dy*dy + 65536);
		int nx = (dx << 8)/length, ny = 65536/length, nz = (dy << 8)/length;
		return (nx * -50 + ny * -10 + nz * -50)/213 + 96;
	}

	private static int raw(Terrain terrain, int plane, int x, int y, int fallback) {
		double h = terrain.height(x, y, plane);
		return Double.isFinite(h) ? (int) -h : fallback;
	}

	static int packHsl(int hue, int saturation, int lightness) {
		if (lightness > 179) saturation /= 2;
		if (lightness > 192) saturation /= 2;
		if (lightness > 217) saturation /= 2;
		if (lightness > 243) saturation /= 2;
		return (hue/4 << 10) + (saturation/32 << 7) + lightness/2;
	}

	static int shade(int hsl, int light) {
		if (hsl == -1) return max(2, min(126, light));
		int l = max(2, min(126, (hsl & 127)*light/128));
		return (hsl & 0xff80) + l;
	}

	private static long key(int plane, int x, int y) { return (long) plane << 48 | (long) (x & 0xffffff) << 24 | (y & 0xffffff); }
	private static int plane(long key) { return (int) (key >>> 48); }
	private static int x(long key) { return (int) (key >>> 24 & 0xffffff); }
	private static int y(long key) { return (int) (key & 0xffffff); }
}
