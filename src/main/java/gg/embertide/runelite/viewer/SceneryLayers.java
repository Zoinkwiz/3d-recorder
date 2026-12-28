package gg.embertide.runelite.viewer;

import gg.embertide.runelite.viewer.Recording.*;
import java.nio.ByteBuffer;
import java.util.*;
import net.runelite.api.Client;

/** Restore unrecorded layers only when the local maps match the recorded revision. */
final class SceneryLayers {
	private static final int MAPS = 5, TERRAIN = 0, LOCATIONS = 1, KEEP = 8;
	final Scene scene;
	private final Client client;
	private final Map<Integer, Map<Long, List<List<Scenery>>>> bridges = CacheModels.lru(8);
	private final Map<Integer, BitSet> upperFlags = CacheModels.lru(8);

	SceneryLayers(Client client, Scene scene, int revision) {
		this.scene = scene;
		this.client = !scene.terrain.instance && revision > 0 && revision == client.getRevision() ? client : null;
	}

	private boolean available(int x, int y) {
		return client != null && x >= 0 && y >= 0 && x < 2048 && y < 2048;
	}

	private static int region(int x, int y) {
		return ((x*ReplayFloor.SIZE) >> 6) << 8 | ((y*ReplayFloor.SIZE) >> 6);
	}

	List<List<Scenery>> tracks(int blockX, int blockY, int plane) {
		long key = Scene.block(blockX, blockY, plane);
		var recorded = scene.nearby.get(key);
		if (plane != 0 || !available(blockX, blockY)) return recorded;
		int x = blockX*ReplayFloor.SIZE, y = blockY*ReplayFloor.SIZE;
		BitSet missing = scene.terrain.missingBridgeObjects(x, y);
		if (missing == null || missing.isEmpty()) return recorded;
		int region = region(blockX, blockY);
		var square = bridges.get(region);
		if (square == null) bridges.put(region, square = loadBridges(region, missing));
		return square.getOrDefault(key, recorded);
	}

	private Map<Long, List<List<Scenery>>> loadBridges(int region, BitSet missing) {
		try {
			var maps = client.getIndex(MAPS);
			byte[] bytes = maps == null ? null : maps.loadData(region, LOCATIONS);
			if (bytes == null || bytes.length > 131072) return Map.of();
			return decode(region, ByteBuffer.wrap(bytes), missing);
		} catch (RuntimeException unavailable) {
			return Map.of();
		}
	}

	private Map<Long, List<List<Scenery>>> decode(int region, ByteBuffer in, BitSet missing) {
		Map<Long, List<List<Scenery>>> blocks = new HashMap<>();
		int baseX = (region >> 8)*64, baseY = (region & 255)*64;
		int id = -1, count = 0;

		for (int delta = smart(in); delta != 0; delta = smart(in)) {
			while (delta == 32767) {
				id += delta;
				delta = smart(in);
			}
			id += delta;
			if (id > 1_000_000) return Map.of();
			int position = 0;
			for (int step = smart(in); step != 0; step = smart(in)) {
				position += step - 1;
				int config = in.get() & 255;
				if (position >= 4*4096) return Map.of();

				if (position >= 4096 || !missing.get(position)) continue;
				int x = baseX + (position >> 6), y = baseY + (position & 63);
				int type = config >> 2;
				if (type > 22 || ++count > 8192) return Map.of();
				int kind = type <= 3 ? 1 : type <= 8 ? 3 : type == 22 ? 2 : 0;
				var object = new Scenery(scene.start, x, y, 3, id, type, config & 3, kind, true);
				long key = Scene.block(x/ReplayFloor.SIZE, y/ReplayFloor.SIZE, 0);
				blocks.computeIfAbsent(key, ignored -> new ArrayList<>()).add(List.of(object));
			}
		}
		if (in.hasRemaining()) return Map.of();
		blocks.forEach((key, tracks) -> {
			var saved = scene.nearby.get(key);
			if (saved != null) tracks.addAll(saved);
		});
		return blocks;
	}

	private static int smart(ByteBuffer in) {
		int first = in.get() & 255;
		return first < 128 ? first : (first - 128) << 8 | (in.get() & 255);
	}

	void appendUpper(int bx, int by, int plane, List<List<Scenery>> target) {
		if (!available(bx, by)) return;
		BitSet flags = null;
		for (int layer = plane + 1; layer <= 3; layer++) {
			var tracks = scene.nearby.get(Scene.block(bx, by, layer));
			if (tracks == null) continue;
			if (flags == null) {
				int region = region(bx, by);
				flags = upperFlags.get(region);
				if (flags == null) upperFlags.put(region, flags = loadFlags(region));
				if (flags.isEmpty()) return;
			}
			for (var track : tracks) {
				var object = track.get(0);
				int physical = layer + (scene.terrain.isBridge(object.x, object.y) ? 1 : 0);
				if (physical <= 3 && flags.get((physical << 12) | ((object.x & 63) << 6) | (object.y & 63))
					&& Double.isFinite(scene.terrain.height(object.x, object.y, physical))) target.add(track);
			}
		}
	}

	private BitSet loadFlags(int region) {
		try {
			var maps = client.getIndex(MAPS);
			byte[] data = maps == null ? null : maps.loadData(region, TERRAIN);
			if (data == null || data.length < 32768 || data.length > 262144) return new BitSet();
			ByteBuffer in = ByteBuffer.wrap(data);
			var kept = new BitSet();
			for (int tile = 0; tile < 4*4096; tile++) {
				for (int code = in.getShort() & 65535; code != 0; code = in.getShort() & 65535) {
					if (code == 1) { in.get(); break; }
					if (code <= 49) in.getShort();
					else if (code <= 81) kept.set(tile, ((code - 49) & KEEP) != 0);
				}
			}
			return kept;
		} catch (RuntimeException unavailable) {
			return new BitSet();
		}
	}
}
