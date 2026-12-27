package gg.embertide.runelite.viewer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A small, reusable square of the recorded floor on the player's display plane. */
final class ReplayFloor
{
	static final int SIZE = 8;
	final List<Triangle> triangles = new ArrayList<>();
	final Set<Integer> textures = new HashSet<>();

	// Only the single render worker materialises deferred patches. The client reads
	// the separate texture set, which is complete when the patch is published.
	private Runnable deferred;

	ReplayFloor() {}

	ReplayFloor(Terrain terrain, int startX, int startY, int plane)
	{
		populate(terrain, startX, startY, plane);
	}

	static ReplayFloor deferred(Terrain terrain, int x, int y, int plane)
	{
		ReplayFloor patch = new ReplayFloor();
		terrain.patchTextures(x, y, plane, patch.textures);
		patch.deferred = () -> patch.populate(terrain, x, y, plane);
		return patch;
	}

	void prepare()
	{
		if (deferred != null)
		{
			deferred.run();
			deferred = null;
		}
	}

	private void populate(Terrain terrain, int startX, int startY, int plane)
	{
		for (int x = startX; x < startX + SIZE; x++)
		{
			for (int y = startY; y < startY + SIZE; y++)
			{
				// A bridge can have an invisible upper tile with the planks supplied by scenery.
				if (plane == 0 && terrain.isBridge(x, y)) { add(terrain.physicalTile(x, y, 0)); }
				add(terrain.tile(x, y, plane));
			}
		}
	}

	void add(Terrain.Tile tile)
	{
		if (tile == null) return;
		List<TileGeometry.Face> faces = TileGeometry.faces(tile.shape(), tile.rotation());
		if (faces.size() != tile.faces())
		{
			return;
		}
		for (int i = 0; i < faces.size(); i++)
		{
			TileGeometry.Face face = faces.get(i);
			int[] hsl = tile.colours(i, face);
			if (hsl != null)
			{
				int texture = tile.texture(i);
				if (texture >= 0 && deferred == null)
				{
					textures.add(texture);
				}
				triangles.add(new Triangle(tile, face, hsl, texture));
			}
		}
	}

	static final class Triangle
	{
		final float[][] points = new float[3][3];
		final float[][] uv;
		final int[] color = new int[3];
		final int texture;

		Triangle(Terrain.Tile tile, TileGeometry.Face face, int[] hsl, int texture)
		{
			this.texture = texture;
			uv = texture < 0 ? null : new float[3][2];
			for (int i = 0; i < 3; i++)
			{
				TileGeometry.Vertex v = face.vertices[i];
				points[i][0] = tile.x * 128f + v.x;
				points[i][1] = tile.y * 128f + v.z;
				points[i][2] = (float) v.interpolate(tile.heights);
				color[i] = ReplayMesh.color(hsl[i], texture);
				if (uv != null)
				{
					uv[i][0] = v.x / 128f;
					uv[i][1] = v.z / 128f;
				}
			}
		}
	}
}
