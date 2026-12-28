package gg.embertide.runelite;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;
import java.util.List;
import net.runelite.api.*;

public final class GroundRows {
	static final int MAX_TILE_CHARS = 96*1024;
	public static final int SIZE = Constants.SCENE_SIZE;
	public static final int HIDDEN = 12345678;

	public interface Sink {
		void tile(int plane, int x, int y, int[] entry);

		void corner(int plane, int x, int y, int height);

		void bridge(int x, int y);

		default void bridge(int x, int y, boolean objectsRecorded) { bridge(x, y); }
	}

	private GroundRows() {
	}

	public static List<JsonObject> of(WorldView view, String dimension) { return of(view, dimension, SIZE, SIZE); }

	public static List<JsonObject> of(WorldView view, String dimension, int sizeX, int sizeY) {
		List<JsonObject> rows = new ArrayList<>();
		var scene = view.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		if (tiles == null) return rows;
		int[][][] heights = view.getTileHeights();
		byte[][][] settings = view.getTileSettings();
		for (int plane = 0; plane < Constants.MAX_Z; plane++) {
			int start = 0, chars = 0;
			List<JsonArray> band = new ArrayList<>();
			for (int x = 0; x < sizeX; x++) {
				var column = new JsonArray(sizeY);
				for (int y = 0; y < sizeY; y++) tile(column, physical(tiles, settings, plane, x, y));
				int length = columnLength(column) + 1;
				if (!band.isEmpty() && chars + length > MAX_TILE_CHARS) {
					rows.add(row(view, dimension, plane, start, band, heights, settings, sizeY));
					start = x;
					chars = 0;
					band = new ArrayList<>();
				}
				band.add(column);
				chars += length;
			}
			rows.add(row(view, dimension, plane, start, band, heights, settings, sizeY));
		}
		return rows;
	}

	// tile() emits a zero or a flat array of integers. Count JSON punctuation and
	// signed digits without building an intermediate string for every column.
	static int columnLength(JsonArray column) {
		int length = 2 + Math.max(0, column.size() - 1);
		for (int y = 0; y < column.size(); y++) {
			var cell = column.get(y);
			if (!cell.isJsonArray()) {
				length += JsonLengths.digits(cell.getAsInt());
				continue;
			}
			var entry = cell.getAsJsonArray();
			length += 2 + Math.max(0, entry.size() - 1);
			for (int i = 0; i < entry.size(); i++) length += JsonLengths.digits(entry.get(i).getAsInt());
		}
		return length;
	}

	static boolean bridge(byte[][][] settings, int x, int y) {
		return x >= 0 && y >= 0 && settings != null && settings.length > 1 && settings[1] != null && x < settings[1].length
			&& settings[1][x] != null && y < settings[1][x].length && (settings[1][x][y] & 2) != 0;
	}

	static Tile physical(Tile[][][] tiles, byte[][][] settings, int plane, int x, int y) {
		if (!bridge(settings, x, y)) return at(tiles, plane, x, y);
		if (plane > 0) return at(tiles, plane - 1, x, y);
		Tile top = at(tiles, 0, x, y);
		return top == null ? null : top.getBridge();
	}

	static Tile at(Tile[][][] tiles, int plane, int x, int y) {
		return plane < tiles.length && tiles[plane] != null && x < tiles[plane].length && tiles[plane][x] != null
			&& y < tiles[plane][x].length ? tiles[plane][x][y] : null;
	}

	static void markBridgeObjects(JsonObject row, BitSet covered) {
		var bridges = row.getAsJsonArray("bridges");
		if (bridges == null || bridges.size() == 0) return;
		for (int i = 0; i < bridges.size(); i += 2) {
			if (!covered.get(bridges.get(i).getAsInt()*SIZE + bridges.get(i + 1).getAsInt())) return;
		}
		row.addProperty("bridge_objects", true);
	}

	private static void tile(JsonArray column, Tile tile) {
		SceneTilePaint paint = tile == null ? null : tile.getSceneTilePaint();
		if (paint != null) {
			int texture = paint.getTexture();
			var entry = new JsonArray(texture >= 0 ? 5 : 4);
			int sw = paint.getSwColor();
			entry.add(RowNumbers.of(sw));
			entry.add(RowNumbers.of(paint.getSeColor() - sw));
			entry.add(RowNumbers.of(paint.getNeColor() - sw));
			entry.add(RowNumbers.of(paint.getNwColor() - sw));
			if (texture >= 0) entry.add(RowNumbers.of(texture));
			column.add(entry);
			return;
		}
		SceneTileModel model = tile == null ? null : tile.getSceneTileModel();
		int[] a = model == null ? null : model.getTriangleColorA(), b = model == null ? null : model.getTriangleColorB();
		int[] c = model == null ? null : model.getTriangleColorC();
		if (a == null || b == null || c == null) {
			column.add(RowNumbers.of(0));
			return;
		}
		var textures = model.getTriangleTextureId();
		int faces = Math.min(a.length, Math.min(b.length, c.length));
		var entry = new JsonArray(2 + 4*faces);
		entry.add(RowNumbers.of(-model.getShape()));
		entry.add(RowNumbers.of(model.getRotation()));
		for (int i = 0; i < faces; i++) {
			entry.add(RowNumbers.of(a[i]));
			entry.add(RowNumbers.of(b[i] - a[i]));
			entry.add(RowNumbers.of(c[i] - a[i]));
			entry.add(RowNumbers.of(textures != null && i < textures.length ? textures[i] : -1));
		}
		column.add(entry);
	}

	private static JsonObject row(WorldView view, String dimension, int plane, int start, List<JsonArray> band,
		int[][][] heights, byte[][][] settings, int sizeY) {
		var row = new JsonObject();
		row.addProperty("base_x", view.getBaseX());
		row.addProperty("base_y", view.getBaseY());
		row.addProperty("plane", plane);
		row.addProperty("x", start);
		row.addProperty("columns", band.size());
		var tiles = new JsonArray(band.size());
		for (var column : band) tiles.add(column);
		row.add("tiles", tiles);
		int[][] grid = heights != null && plane < heights.length ? heights[plane] : null;
		if (grid != null) {
			var corners = new JsonArray(band.size() + 1);
			for (int x = start; x <= start + band.size() && x < grid.length; x++) {
				int[] values = grid[x];
				int count = values == null ? 0 : Math.min(sizeY + 1, values.length);
				var column = new JsonArray(count);
				for (int y = 0; y < count; y++) column.add(RowNumbers.of(y == 0 ? values[0] : values[y] - values[y - 1]));
				corners.add(column);
			}
			row.add("heights", corners);
		}
		if (plane == 1) {
			var bridges = new JsonArray();
			for (int x = start; x < start + band.size(); x++) {
				for (int y = 0; y < sizeY; y++) {
					if (bridge(settings, x, y)) { bridges.add(RowNumbers.of(x)); bridges.add(RowNumbers.of(y)); }
				}
			}
			row.add("bridges", bridges);
		}
		row.addProperty("dimension", dimension);
		return row;
	}

	public static void read(JsonObject row, Sink sink) throws IOException {
		read(row, sink, number(row, "base_x"), number(row, "base_y"), SIZE, SIZE, true);
	}

	public static void readDeck(JsonObject row, Sink sink, int width, int height) throws IOException {
		read(row, sink, 0, 0, width, height, false);
	}

	private static void read(JsonObject row, Sink sink, int baseX, int baseY, int width, int length, boolean mainWorld) throws IOException {
		int plane = number(row, "plane"), x0 = number(row, "x");
		JsonArray tiles = array(row, "tiles"), heights = array(row, "heights"), bridges = array(row, "bridges");
		if (width < 1 || width > SIZE || length < 1 || length > SIZE
			|| baseX < 0 || baseY < 0 || baseX > 20_000 || baseY > 20_000 || plane < 0 || plane > 3 || x0 < 0 || x0 + tiles.size() > width
			|| heights.size() > tiles.size() + 1 || bridges.size() % 2 != 0 || bridges.size() > 2*SIZE*SIZE) {
			throw new IOException("Invalid ground row");
		}
		for (int c = 0; c < tiles.size(); c++) {
			var column = tiles.get(c).getAsJsonArray();
			if (column.size() != length) throw new IOException("Invalid ground column");
			for (int y = 0; y < length; y++) {
				var e = column.get(y);
				if (!e.isJsonArray() && e.getAsInt() != 0) throw new IOException("Invalid ground tile");
				sink.tile(plane, baseX + x0 + c, baseY + y, e.isJsonArray() ? entry(e.getAsJsonArray()) : null);
			}
		}
		for (int c = 0; c < heights.size(); c++) {
			var column = heights.get(c).getAsJsonArray();
			if (column.size() > length + 1) throw new IOException("Invalid ground heights");
			int height = 0;
			for (int y = 0; y < column.size(); y++) {
				height += value(column, y, 1 << 20);
				if (Math.abs(height) > 1 << 20) throw new IOException("Invalid ground height");
				sink.corner(plane, baseX + x0 + c, baseY + y, height);
			}
		}
		var flag = row.get("bridge_objects");
		boolean objectsRecorded = mainWorld && plane == 1 && flag != null && flag.isJsonPrimitive()
			&& flag.getAsJsonPrimitive().isBoolean() && flag.getAsBoolean();
		for (int i = 0; i < bridges.size(); i += 2) {
			int x = value(bridges, i, SIZE), y = value(bridges, i + 1, SIZE);
			if (x < 0 || y < 0 || x >= width || y >= length) throw new IOException("Invalid bridge tile");
			sink.bridge(baseX + x, baseY + y, objectsRecorded);
		}
	}

	private static int[] entry(JsonArray a) throws IOException {
		if (a.size() == 0) throw new IOException("Invalid ground tile");
		if (a.get(0).getAsDouble() >= 0) {
			if (a.size() != 4 && a.size() != 5) throw new IOException("Invalid ground paint");
			int sw = colour(a, 0);
			return new int[]{0, sw, sw + colour(a, 1), sw + colour(a, 2), sw + colour(a, 3), a.size() == 5 ? texture(a, 4) : -1};
		}
		int shape = -value(a, 0, 16), faces = (a.size() - 2)/4, rotation = value(a, 1, 16);
		if (shape < 2 || shape > 12 || rotation < 0 || rotation > 3 || (a.size() - 2) % 4 != 0 || faces < 1 || faces > 6) {
			throw new IOException("Invalid shaped ground tile");
		}
		var entry = new int[a.size()];
		entry[0] = shape;
		entry[1] = rotation;
		for (int at = 2; at < a.size(); at += 4) {
			entry[at] = colour(a, at);
			entry[at + 1] = entry[at] + colour(a, at + 1);
			entry[at + 2] = entry[at] + colour(a, at + 2);
			entry[at + 3] = texture(a, at + 3);
		}
		return entry;
	}

	private static int colour(JsonArray a, int i) throws IOException { return value(a, i, 16_777_215); }

	private static int texture(JsonArray a, int i) throws IOException {
		int v = value(a, i, 65535);
		if (v < -1) throw new IOException("Invalid ground texture");
		return v;
	}

	private static int value(JsonElement e, int limit) throws IOException {
		double v = e == null || e.isJsonNull() ? 0 : e.getAsDouble();
		if (v != Math.rint(v) || Math.abs(v) > limit) throw new IOException("Invalid ground value");
		return (int) v;
	}

	private static int value(JsonArray a, int i, int limit) throws IOException { return value(a.get(i), limit); }

	private static int number(JsonObject o, String key) throws IOException { return value(o.get(key), 1 << 20); }

	private static JsonArray array(JsonObject o, String key) {
		return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
	}
}
