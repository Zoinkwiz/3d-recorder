package gg.embertide.runelite.viewer;

import net.runelite.api.GameObject;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.gameval.ObjectID;

/**
 * Says whether a world view is a player-owned house. A house is an instance, so coordinates alone cannot tell it
 * apart from other instances. Two signs count: an exit portal in the scene, in any of its looks, or chunks copied
 * from the house room templates. The templates still match when the portal is hidden by another plugin, replaced in
 * the garden, or given a look this list does not know yet.
 */
final class HouseGate
{
	/** The house's exit portal in each of its looks: the original, and the Wilderness one. */
	static final int[] EXIT_PORTALS = {ObjectID.POH_EXIT_PORTAL, ObjectID.POH_EXIT_PORTAL_WILDERNESS};
	/**
	 * Map squares holding the house room templates: ground-floor rooms in 7790, rooms above it in 7791. Read from
	 * the instance template chunks of house recordings.
	 */
	static final int[] HOUSE_TEMPLATE_REGIONS = {7790, 7791};

	private HouseGate()
	{
	}

	static boolean containsHouse(WorldView view)
	{
		if (view == null || !view.isInstance())
		{
			return false;
		}
		return copiesHouseTemplates(view.getInstanceTemplateChunks()) || hasExitPortal(view);
	}

	/** True when any chunk of the instance is copied from a house room template. */
	static boolean copiesHouseTemplates(int[][][] chunks)
	{
		if (chunks == null)
		{
			return false;
		}
		for (int[][] plane : chunks)
		{
			if (plane == null)
			{
				continue;
			}
			for (int[] column : plane)
			{
				if (column == null)
				{
					continue;
				}
				for (int chunk : column)
				{
					if (chunk != -1 && isHouseTemplateRegion(templateRegion(chunk)))
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	/** The map square an instance chunk is copied from, decoded as the client packs it. */
	static int templateRegion(int chunk)
	{
		int chunkX = chunk >> 14 & 0x3FF;
		int chunkY = chunk >> 3 & 0x7FF;
		return (chunkX >> 3) << 8 | chunkY >> 3;
	}

	static boolean isHouseTemplateRegion(int region)
	{
		for (int house : HOUSE_TEMPLATE_REGIONS)
		{
			if (region == house)
			{
				return true;
			}
		}
		return false;
	}

	static boolean isExitPortal(int id)
	{
		for (int portal : EXIT_PORTALS)
		{
			if (id == portal)
			{
				return true;
			}
		}
		return false;
	}

	private static boolean hasExitPortal(WorldView view)
	{
		if (view.getScene() == null)
		{
			return false;
		}
		Tile[][][] planes = view.getScene().getTiles();
		if (planes == null)
		{
			return false;
		}
		for (Tile[][] plane : planes)
		{
			if (plane == null)
			{
				continue;
			}
			for (Tile[] column : plane)
			{
				if (column == null)
				{
					continue;
				}
				for (Tile tile : column)
				{
					if (tile == null || tile.getGameObjects() == null)
					{
						continue;
					}
					for (GameObject object : tile.getGameObjects())
					{
						if (object != null && isExitPortal(object.getId()))
						{
							return true;
						}
					}
				}
			}
		}
		return false;
	}
}
