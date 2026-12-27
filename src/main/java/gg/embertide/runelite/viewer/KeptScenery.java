package gg.embertide.runelite.viewer;

import java.nio.ByteBuffer;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;

/** A tile with flag 8 keeps its contents even when higher storeys are hidden.
 * The map supplies only the flag. All object identities and changes must be recorded. */
final class KeptScenery
{
	private static final int MAPS = 5, TERRAIN = 0, KEEP = 8;
	private final Client client;
	private final Recording.Scene scene;
	private final Map<Integer, BitSet> squares = new LinkedHashMap<>(8, .75f, true);

	KeptScenery(Client client, Recording.Scene scene, int revision)
	{
		this.scene = scene;
		this.client = !scene.terrain.instance && revision > 0 && revision == client.getRevision() ? client : null;
	}

	/** Called only on a neighbourhood change, never for every frame or every actor. */
	void append(int bx, int by, int plane, List<List<Recording.Scenery>> target)
	{
		if (client == null || bx < 0 || by < 0 || bx >= 2048 || by >= 2048) return;
		BitSet flags = null;
		for (int layer = plane + 1; layer <= 3; layer++)
		{
			List<List<Recording.Scenery>> tracks = scene.nearby.get(Recording.Scene.block(bx, by, layer));
			if (tracks == null) continue;
			if (flags == null)
			{
				int region = ((bx * ReplayFloor.SIZE) >> 6) << 8 | ((by * ReplayFloor.SIZE) >> 6);
				flags = squares.get(region);
				if (flags == null)
				{
					flags = load(region);
					if (squares.size() >= 8) squares.remove(squares.keySet().iterator().next());
					squares.put(region, flags);
				}
				if (flags.isEmpty()) return;
			}
			for (List<Recording.Scenery> track : tracks)
			{
				Recording.Scenery object = track.get(0);
				int physical = layer + (scene.terrain.isBridge(object.x, object.y) ? 1 : 0);
				if (physical <= 3 && flags.get((physical << 12) | ((object.x & 63) << 6) | (object.y & 63))
					&& Double.isFinite(scene.terrain.height(object.x, object.y, physical))) target.add(track);
			}
		}
	}

	private BitSet load(int region)
	{
		try
		{
			IndexDataBase maps = client.getIndex(MAPS);
			byte[] data = maps == null ? null : maps.loadData(region, TERRAIN);
			if (data == null || data.length < 32768 || data.length > 262144) return new BitSet();
			ByteBuffer in = ByteBuffer.wrap(data);
			BitSet kept = new BitSet();
			for (int tile = 0; tile < 4 * 4096; tile++)
			{
				for (int code = in.getShort() & 65535; code != 0; code = in.getShort() & 65535)
				{
					if (code == 1) { in.get(); break; }
					if (code <= 49) in.getShort();
					else if (code <= 81) kept.set(tile, ((code - 49) & KEEP) != 0);
				}
			}
			return kept;
		}
		catch (RuntimeException unavailable)
		{
			// Never let missing or incomplete terrain affect other recorded layers.
			return new BitSet();
		}
	}
}
