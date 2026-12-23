package gg.embertide.runelite.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GroundObject;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.hooks.DrawCallbacks;
import net.runelite.client.callback.RenderCallbackManager;
import org.junit.Test;

public class HouseIsolationTest
{
	private static GameObject object(int type)
	{
		GameObject object = mock(GameObject.class);
		// The bits around the type are set, so that only the type decides.
		when(object.getHash()).thenReturn(1234L << 20 | 1L << 19 | (long) type << 16 | 0xffffL);
		return object;
	}

	@Test
	public void hidesTheHouseAndNothingAlive()
	{
		Client client = mock(Client.class);
		when(client.getDrawCallbacks()).thenReturn(mock(DrawCallbacks.class));
		Scene house = mock(Scene.class), other = mock(Scene.class);
		HouseIsolation isolation = new HouseIsolation(client, mock(RenderCallbackManager.class));
		assertTrue(isolation.drawObject(house, object(2)));

		isolation.hide(house);
		assertFalse(isolation.drawTile(house, mock(Tile.class)));
		assertFalse(isolation.drawObject(house, mock(GroundObject.class)));
		// TileObject.getHash: 0 player, 1 NPC, 2 object, 3 item, 4 world entity.
		for (int type = 0; type < 8; type++)
		{
			assertEquals("type " + type, type != 2, isolation.drawObject(house, object(type)));
		}
		assertTrue(isolation.drawTile(other, mock(Tile.class)));
		assertTrue(isolation.drawObject(other, object(2)));

		isolation.close();
		assertTrue(isolation.drawObject(house, object(2)));
	}
}
