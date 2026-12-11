package gg.embertide.runelite.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HouseGateTest
{
	// Template chunks as recorded by the plugin: a house, and three instances that are not houses.
	private static final int HOUSE_GROUND = 54320000, HOUSE_UPSTAIRS = 54352834;
	private static final int OTHER_9007 = 4656116, OTHER_7768 = 4036144, OTHER_5941 = 3018048;

	private static int[][][] instance(int... chunks)
	{
		int[][][] planes = new int[4][13][13];
		for (int[][] plane : planes)
		{
			for (int[] column : plane)
			{
				java.util.Arrays.fill(column, -1);
			}
		}
		for (int i = 0; i < chunks.length; i++)
		{
			planes[0][i % 13][i / 13] = chunks[i];
		}
		return planes;
	}

	@Test
	public void decodesTheMapSquareAChunkIsCopiedFrom()
	{
		assertEquals(7790, HouseGate.templateRegion(HOUSE_GROUND));
		assertEquals(7791, HouseGate.templateRegion(HOUSE_UPSTAIRS));
		assertEquals(9007, HouseGate.templateRegion(OTHER_9007));
	}

	@Test
	public void aHouseIsKnownByItsTemplatesWithoutAPortal()
	{
		assertTrue(HouseGate.copiesHouseTemplates(instance(HOUSE_GROUND)));
		assertTrue(HouseGate.copiesHouseTemplates(instance(HOUSE_UPSTAIRS)));
	}

	@Test
	public void otherInstancesAreNotHouses()
	{
		assertFalse(HouseGate.copiesHouseTemplates(instance(OTHER_9007, OTHER_7768, OTHER_5941)));
		assertFalse(HouseGate.copiesHouseTemplates(instance()));
		assertFalse(HouseGate.copiesHouseTemplates(null));
		assertFalse(HouseGate.copiesHouseTemplates(new int[][][]{null, {null}}));
	}

	@Test
	public void bothExitPortalLooksCount()
	{
		assertTrue(HouseGate.isExitPortal(4525));
		assertTrue(HouseGate.isExitPortal(60789));
		assertFalse(HouseGate.isExitPortal(15478));
	}
}
