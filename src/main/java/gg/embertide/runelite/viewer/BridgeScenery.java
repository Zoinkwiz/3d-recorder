package gg.embertide.runelite.viewer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;

/** Fill gaps under bridges in older recordings using the matching client's static map.
 * Keep this local to the viewer. Neither the recording nor its time-varying tracks change. */
final class BridgeScenery
{
	private static final int MAPS = 5, LOCATIONS = 1;
	private final Recording.Scene scene;
	private final Client client;
	private final Map<Integer, Map<Long, List<List<Recording.Scenery>>>> squares = new LinkedHashMap<>(8, .75f, true);

	BridgeScenery(Client client, Recording.Scene scene, int revision)
	{
		this.scene = scene;
		this.client = !scene.terrain.instance && revision > 0 && revision == client.getRevision() ? client : null;
	}

	List<List<Recording.Scenery>> tracks(int blockX, int blockY, int plane)
	{
		long key = Recording.Scene.block(blockX, blockY, plane);
		List<List<Recording.Scenery>> recorded = scene.nearby.get(key);
		if (client == null || plane != 0 || blockX < 0 || blockY < 0 || blockX >= 2048 || blockY >= 2048)
		{
			return recorded;
		}
		int x = blockX * ReplayFloor.SIZE, y = blockY * ReplayFloor.SIZE;
		BitSet missing = scene.terrain.missingBridgeObjects(x, y);
		if (missing == null || missing.isEmpty()) return recorded;
		int region = (x >> 6) << 8 | (y >> 6);
		Map<Long, List<List<Recording.Scenery>>> square = squares.get(region);
		if (square == null)
		{
			square = load(region, missing);
			if (squares.size() >= 8) squares.remove(squares.keySet().iterator().next());
			squares.put(region, square);
		}
		return square.getOrDefault(key, recorded);
	}

	private Map<Long, List<List<Recording.Scenery>>> load(int region, BitSet missing)
	{
		try
		{
			IndexDataBase maps = client.getIndex(MAPS);
			byte[] bytes = maps == null ? null : maps.loadData(region, LOCATIONS);
			if (bytes == null || bytes.length > 131072) return Map.of();
			return decode(region, ByteBuffer.wrap(bytes), missing);
		}
		catch (RuntimeException unavailable)
		{
			// Missing or unreadable maps must never prevent playback of the saved scene.
			return Map.of();
		}
	}

	private Map<Long, List<List<Recording.Scenery>>> decode(int region, ByteBuffer in, BitSet missing)
	{
		Map<Long, List<List<Recording.Scenery>>> blocks = new HashMap<>();
		int baseX = (region >> 8) * 64, baseY = (region & 255) * 64;
		int id = -1, count = 0;
		// Object IDs and packed tile positions are both delta-coded. An ID delta
		// may span several unsigned smarts, with 32767 indicating continuation.
		for (int delta = smart(in); delta != 0; delta = smart(in))
		{
			while (delta == 32767)
			{
				id += delta;
				delta = smart(in);
			}
			id += delta;
			if (id > 1_000_000) return Map.of();
			int position = 0;
			for (int step = smart(in); step != 0; step = smart(in))
			{
				position += step - 1;
				int config = in.get() & 255;
				if (position >= 4 * 4096) return Map.of();
				// Only physical plane zero can be the ground below a bridge.
				if (position >= 4096 || !missing.get(position)) continue;
				int x = baseX + (position >> 6), y = baseY + (position & 63);
				int type = config >> 2;
				if (type > 22 || ++count > 8192) return Map.of();
				int kind = type <= 3 ? 1 : type <= 8 ? 3 : type == 22 ? 2 : 0;
				Recording.Scenery object = new Recording.Scenery(scene.start, x, y, 3, id, type, config & 3, kind, true);
				long key = Recording.Scene.block(x / ReplayFloor.SIZE, y / ReplayFloor.SIZE, 0);
				blocks.computeIfAbsent(key, ignored -> new ArrayList<>()).add(List.of(object));
			}
		}
		if (in.hasRemaining()) return Map.of();
		blocks.forEach((key, tracks) ->
		{
			List<List<Recording.Scenery>> saved = scene.nearby.get(key);
			if (saved != null) tracks.addAll(saved);
		});
		return blocks;
	}

	private static int smart(ByteBuffer in)
	{
		int first = in.get() & 255;
		return first < 128 ? first : (first - 128) << 8 | (in.get() & 255);
	}
}
