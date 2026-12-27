package gg.embertide.runelite.viewer;

import gg.embertide.runelite.GroundRows;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The ground a recording saved: its osrs.ground rows, keyed by world tile and map plane, or for a recording without them a floor
 * SnapshotTerrain builds once from snapshot cells on the client thread. Otherwise immutable during playback.
 * Each scene load the recorder wrote replaces the tiles it covered.
 */
final class Terrain implements GroundRows.Sink
{
	static final int MAX_TILES = 600_000, MAX_BLOCKS = 1024;
	boolean instance;
	int baseX, baseY;
	/** An instance's corner heights from its osrs.instance_heights row, for a recording without ground rows; [plane][scene x][scene y]. */
	final int[][][] instanceHeights = new int[4][][];
	private final Map<Long, Block> blocks = new HashMap<>();
	private int tiles;
	/** Ground past the budget is left out; a long walk keeps its first areas. */
	boolean truncated;

	/** Whether this scene has ground: osrs.ground rows, or a floor built from snapshot cells. */
	boolean recorded() { return !blocks.isEmpty(); }
	/** The floor was built from spatial snapshot cells (a recording without osrs.ground rows), or that was tried. */
	boolean sampled;

	@Override
	public void tile(int plane, int x, int y, int[] entry)
	{
		Block block = block(plane, x, y, true);
		if (block == null)
		{
			return;
		}
		int i = index(x, y);
		if (block.tiles[i] == null && entry != null)
		{
			if (tiles >= MAX_TILES)
			{
				truncated = true;
				return;
			}
			tiles++;
		}
		else if (block.tiles[i] != null && entry == null)
		{
			tiles--;
		}
		block.tiles[i] = entry;
	}

	@Override
	public void corner(int plane, int x, int y, int height)
	{
		Block block = block(plane, x, y, true);
		if (block != null)
		{
			block.heights[index(x, y)] = height;
		}
	}

	@Override
	public void bridge(int x, int y)
	{
		bridge(x, y, false);
	}

	@Override
	public void bridge(int x, int y, boolean objectsRecorded)
	{
		Block block = block(1, x, y, true);
		if (block != null)
		{
			block.bridge[index(x, y)] = true;
			block.bridgePatches[patch(x, y)] = true;
			block.missingObjects.set(index(x, y), !objectsRecorded);
		}
	}

	void recordedBridgeObject(int x, int y)
	{
		Block block = block(1, x, y, false);
		if (block != null) block.missingObjects.clear(index(x, y));
	}

	/** Positions in a 64 by 64 map square, in the same order as the cache layout. */
	BitSet missingBridgeObjects(int x, int y)
	{
		Block block = block(1, x, y, false);
		return block == null ? null : block.missingObjects;
	}

	boolean isBridge(int x, int y)
	{
		Block block = block(1, x, y, false);
		return block != null && block.bridge[index(x, y)];
	}

	boolean hasBridgeInPatch(int x, int y)
	{
		Block block = block(1, x, y, false);
		return block != null && block.bridgePatches[patch(x, y)];
	}

	private static int patch(int x, int y)
	{
		return (x & 63) / ReplayFloor.SIZE * (64 / ReplayFloor.SIZE) + (y & 63) / ReplayFloor.SIZE;
	}

	// An aligned patch fits within a single map square. Collect only the texture IDs
	// needed on the client thread. Geometry can then be built on the render worker.
	void patchTextures(int x, int y, int plane, Set<Integer> result)
	{
		Block base = block(plane, x, y, false);
		Block bridges = block(1, x, y, false);
		Block upper = plane < 3 && bridges != null ? block(plane + 1, x, y, false) : null;
		for (int dx = 0; dx < ReplayFloor.SIZE; dx++)
		{
			for (int dy = 0; dy < ReplayFloor.SIZE; dy++)
			{
				int i = index(x + dx, y + dy);
				boolean raised = plane < 3 && bridges != null && bridges.bridge[i];
				if (raised && upper != null) textures(upper.tiles[i], result);
				if (base != null && (!raised || plane == 0)) textures(base.tiles[i], result);
			}
		}
	}

	private static void textures(int[] tile, Set<Integer> result)
	{
		if (tile == null) return;
		for (int i = 5; i < tile.length; i += 4) if (tile[i] >= 0) result.add(tile[i]);
	}

	Tile tile(int x, int y, int plane)
	{
		return physicalTile(x, y, mapPlane(x, y, plane));
	}

	Tile physicalTile(int x, int y, int p)
	{
		if (p < 0 || p > 3)
		{
			return null;
		}
		Block block = block(p, x, y, false);
		int[] entry = block == null ? null : block.tiles[index(x, y)];
		if (entry == null)
		{
			return null;
		}
		double[] heights = {height(x, y, p), height(x + 1, y, p), height(x + 1, y + 1, p), height(x, y + 1, p)};
		for (double h : heights)
		{
			if (!Double.isFinite(h))
			{
				return null;
			}
		}
		return new Tile(x, y, p, entry, heights);
	}

	/** Corner height on a physical map plane, up positive, or NaN where nothing was recorded. */
	double height(int x, int y, int plane)
	{
		if (plane < 0 || plane > 3)
		{
			return Double.NaN;
		}
		Block block = block(plane, x, y, false);
		int h = block == null ? Integer.MIN_VALUE : block.heights[index(x, y)];
		if (h != Integer.MIN_VALUE)
		{
			return -h;
		}
		int[][] grid = instance ? instanceHeights[plane] : null;
		int dx = x - baseX, dy = y - baseY;
		return grid != null && dx >= 0 && dx < grid.length && grid[dx] != null && dy >= 0 && dy < grid[dx].length
			? -grid[dx][dy] : Double.NaN;
	}

	/** Height inside a tile, interpolated between its recorded corners. */
	double surface(double x, double y, int plane)
	{
		// A bridge flag belongs to the tile. Its neighbours can be water even at a shared corner.
		return physicalSurface(x, y, mapPlane((int) Math.floor(x), (int) Math.floor(y), plane));
	}

	double physicalSurface(double x, double y, int p)
	{
		int tx = (int) Math.floor(x), ty = (int) Math.floor(y);
		return interpolate(x - tx, y - ty, height(tx, ty, p), height(tx + 1, ty, p), height(tx + 1, ty + 1, p), height(tx, ty + 1, p));
	}

	static double interpolate(double fx, double fy, double a, double b, double c, double d)
	{
		return (a * (1 - fx) + b * fx) * (1 - fy) + (d * (1 - fx) + c * fx) * fy;
	}

	private int mapPlane(int x, int y, int plane)
	{
		return plane >= 0 && plane < 3 && isBridge(x, y) ? plane + 1 : plane;
	}

	private Block block(int plane, int x, int y, boolean create)
	{
		long key = (long) plane << 40 | (long) (x >> 6 & 0xfffff) << 20 | (y >> 6 & 0xfffff);
		Block block = blocks.get(key);
		if (block == null && create)
		{
			if (blocks.size() >= MAX_BLOCKS)
			{
				truncated = true;
				return null;
			}
			block = new Block();
			blocks.put(key, block);
		}
		return block;
	}

	private static int index(int x, int y) { return (x & 63) << 6 | (y & 63); }

	private static final class Block
	{
		final int[][] tiles = new int[4096][];
		final int[] heights = new int[4096];
		final boolean[] bridge = new boolean[4096];
		final boolean[] bridgePatches = new boolean[4096 / (ReplayFloor.SIZE * ReplayFloor.SIZE)];
		final BitSet missingObjects = new BitSet();
		Block() { Arrays.fill(heights, Integer.MIN_VALUE); }
	}

	static final class Tile
	{
		final int x, y, plane;
		final int[] entry;
		final double[] heights;
		Tile(int x, int y, int plane, int[] entry, double[] heights)
		{ this.x = x; this.y = y; this.plane = plane; this.entry = entry; this.heights = heights; }
		boolean paint() { return entry[0] == 0; }
		int shape() { return entry[0]; }
		int rotation() { return paint() ? 0 : entry[1]; }
		int faces() { return paint() ? 2 : (entry.length - 2) / 4; }

		int texture(int face) { return paint() ? entry[5] : entry[5 + face * 4]; }

		/** Paint colours follow SW, SE, NE, NW. Shaped tiles store the three values per face. */
		int[] colours(int face, TileGeometry.Face geometry)
		{
			int at = 2 + face * 4;
			int[] values = new int[3];
			for (int i = 0; i < 3; i++)
			{
				values[i] = entry[paint() ? 1 + geometry.vertices[i].cornerA : at + i];
				if ((paint() || i == 0) && values[i] == GroundRows.HIDDEN)
				{
					return null;
				}
			}
			return values;
		}
	}
}
