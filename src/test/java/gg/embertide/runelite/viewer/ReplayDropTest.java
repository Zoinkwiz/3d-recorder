package gg.embertide.runelite.viewer;

import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.ItemComposition;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static org.mockito.Mockito.*;
import static org.junit.Assert.*;

public class ReplayDropTest
{
	private static final String ORIGIN = "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}";

	private static String row(int t, String scope, String items)
	{
		return "{'type':'osrs.ground_items','elapsed_s':" + t + ",'payload':{'scope':'" + scope
			+ "','base_x':10,'base_y':10,'size':8,'items':[" + items + "]}}";
	}

	private static int count(Recording.Scene scene, double time)
	{
		int count = 0;
		for (List<Recording.Drop> slot : scene.drops)
		{
			Recording.Drop d = Recording.at(slot, time);
			if (d != null && time < d.end) count += d.quantity;
		}
		return count;
	}

	@Test
	public void replacementOnlyClearsItsBoxAndSeeksReuseSlots() throws Exception
	{
		Recording.Scene scene = ReplayActorsTest.read(ORIGIN,
			row(1, "scene", "[10,10,0,2,7],[18,10,0,2,1]"),
			row(1, "baseline", "[11,10,1,2,3]"),
			row(2, "despawned", "[10,10,0,2,7]"),
			row(3, "spawned", "[10,10,0,2,1]"),
			row(4, "scene", "[10,10,0,2,12]")).sceneAt(0);
		assertEquals(3, scene.drops.size());
		assertEquals(13, count(scene, 4));
		assertEquals(4, count(scene, 2));
		assertEquals(5, count(scene, 3));
		assertEquals(11, count(scene, 1));
		assertEquals(0, count(scene, .999));
	}

	@Test
	public void malformedAndExcessItemsAreSkipped() throws Exception
	{
		Recording.Scene scene = ReplayActorsTest.read(ORIGIN,
			row(1, "spawned", "[1,1,4,4,4],[1,1,1,2.5,5],[null,0,0,0,1],[1,1,2,1,0]"),
			row(2, "baseline", "[1,1,0,1,1],".repeat(300) + "[1,1,0,1,1]")).sceneAt(0);
		assertEquals(0, count(scene, 1));
		assertEquals(256, count(scene, 2));
	}

	@Test
	public void usesStackThresholdsAndScale()
	{
		Definitions.ItemDef d = Definitions.item(new byte[]{100,0,5,0,2,101,0,6,0,8,110,0,80,0});
		assertEquals(1, d.variant(1, 1));
		assertEquals(5, d.variant(1, 7));
		assertEquals(6, d.variant(1, 8));
		assertEquals(80, d.sizeX);
	}

	@Test
	public void drawsOnlyActiveNearbyItemsOnThisPlane() throws Exception
	{
		Recording r = ReplayActorsTest.read(ORIGIN, row(1, "spawned", "[11,10,0,2,1],[1,1,2,4,1],[60,60,0,3,1]"),
			row(2, "despawned", "[11,10,0,2,1]"));
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		ItemComposition def = mock(ItemComposition.class);
		ModelData data = mock(ModelData.class);
		Model model = mock(Model.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(client.getItemCount()).thenReturn(5);
		when(config.loadData(Definitions.ITEM, 2)).thenReturn(new byte[]{0});
		when(client.getItemDefinition(2)).thenReturn(def);
		when(def.getInventoryModel()).thenReturn(71);
		when(client.loadModelData(71)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64,768,-50,-10,-50)).thenReturn(model);
		when(model.getVerticesCount()).thenReturn(3);
		when(model.getFaceCount()).thenReturn(1);
		when(model.getVerticesX()).thenReturn(new float[3]);
		when(model.getVerticesY()).thenReturn(new float[3]);
		when(model.getVerticesZ()).thenReturn(new float[3]);
		when(model.getFaceIndices1()).thenReturn(new int[]{0});
		when(model.getFaceIndices2()).thenReturn(new int[]{1});
		when(model.getFaceIndices3()).thenReturn(new int[]{2});
		when(model.getFaceColors1()).thenReturn(new int[]{50});
		when(model.getFaceColors2()).thenReturn(new int[]{50});
		when(model.getFaceColors3()).thenReturn(new int[]{50});
		FloatingScene scene = new FloatingScene(client);
		assertEquals(1, scene.capture(r, 1, ReplayCamera.HOME).drops.size());
		assertEquals(0, scene.capture(r, 2, ReplayCamera.HOME).drops.size());
		assertEquals(11.5, scene.capture(r, 1, ReplayCamera.HOME).drops.get(0).x, .001);
		verify(client, times(1)).loadModelData(71);
	}
}
