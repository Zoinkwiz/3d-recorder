package gg.embertide.runelite.viewer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.ModelData;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class KeptSceneryTest
{
	private final Client client = mock(Client.class);
	private final IndexDataBase maps = mock(IndexDataBase.class);
	private final List<List<Recording.Scenery>> target = new ArrayList<>();
	private static final int REGION = (1 << 8) | 2;
	private Recording recording;
	private Recording.Scene scene;

	@Before
	public void setup() throws Exception
	{
		when(client.getRevision()).thenReturn(243);
		when(client.getIndex(5)).thenReturn(maps);
		recording = ReplayActorsTest.read("{'type':'osrs.poses','payload':{'poses':[['player',65,130,0,0,0,-1,-1,0,-1,-1]]}}");
		recording.revision = 243;
		scene = recording.sceneAt(0);
		// Two anchors on the same display plane. The bridge lifts just the first to physical plane 2.
		scene.terrain.bridge(65, 130, true);
		for (int y = 130; y <= 132; y++)
		{
			for (int x = 65; x <= 66; x++)
			{
				scene.terrain.corner(1, x, y, -296);
				scene.terrain.corner(2, x, y, -536);
			}
		}
		scene.nearby.put(Recording.Scene.block(8, 16, 1), List.of(
			List.of(new Recording.Scenery(0, 65, 130, 1, 8, 10, 0, 0, true),
				new Recording.Scenery(1, 65, 130, 1, 8, 10, 0, 0, false)),
			List.of(new Recording.Scenery(0, 65, 131, 1, 9, 10, 0, 0, true))));
	}

	private static byte[] terrain(int plane)
	{
		ByteBuffer map = ByteBuffer.allocate(33000);
		for (int tile = 0; tile < 16384; tile++)
		{
			if (tile == 0) map.putShort((short) 3).putShort((short) 123).putShort((short) 1).put((byte) 16);
			else
			{
				if (tile == plane * 4096 + 66 || tile == plane * 4096 + 67) map.putShort((short) 61);
				map.putShort((short) 0);
			}
		}
		return Arrays.copyOf(map.array(), map.position());
	}

	@Test
	public void onlyKeptOnThePhysicalPlaneAndOriginalTimeRange()
	{
		when(maps.loadData(REGION, 0)).thenReturn(terrain(2));
		SceneryLayers kept = new SceneryLayers(client, scene, 243);
		kept.appendUpper(8, 16, 0, target);
		assertEquals(1, target.size());
		assertEquals(8, Recording.at(target.get(0), 0).id);
		assertFalse(Recording.at(target.get(0), 1).present);
		target.clear();
		kept.appendUpper(8, 16, 0, target);
		assertEquals(1, target.size());
		verify(maps).loadData(REGION, 0);
	}

	@Test
	public void aNormalUpperObjectRespectsItsOwnPlaneWithoutDuplicates()
	{
		when(maps.loadData(REGION, 0)).thenReturn(terrain(1));
		SceneryLayers kept = new SceneryLayers(client, scene, 243);
		kept.appendUpper(8, 16, 0, target);
		assertEquals(1, target.size());
		assertEquals(9, target.get(0).get(0).id);
		target.clear();
		kept.appendUpper(8, 16, 1, target);
		assertTrue(target.isEmpty());
	}

	@Test
	public void skipInstancesUnknownRevisionsAndUnrecordedLocations()
	{
		new SceneryLayers(client, scene, 0).appendUpper(8, 16, 0, target);
		new SceneryLayers(client, scene, 241).appendUpper(8, 16, 0, target);
		new SceneryLayers(client, scene, 243).appendUpper(9, 16, 0, target);
		scene.terrain.instance = true;
		new SceneryLayers(client, scene, 243).appendUpper(8, 16, 0, target);
		assertTrue(target.isEmpty());
		verify(client, never()).getIndex(5);
	}

	@Test
	public void rejectShortAndIncompleteTerrainEvenAfterAFlag()
	{
		byte[] map = terrain(2);
		when(maps.loadData(REGION, 0)).thenReturn(Arrays.copyOf(map, map.length - 1))
			.thenReturn(new byte[4]).thenReturn(null).thenThrow(new IllegalStateException());
		for (int i = 0; i < 4; i++) new SceneryLayers(client, scene, 243).appendUpper(8, 16, 0, target);
		assertTrue(target.isEmpty());
	}

	@Test
	public void bridgeUpperPieceKeepsItsHeightAndNeverUsesThePavingBudget()
	{
		when(maps.loadData(REGION, 0)).thenReturn(terrain(2));
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		ModelData data = mock(ModelData.class);
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		var model = FloatingSceneTest.triangle();
		when(data.light(64, 768, -50, -10, -50)).thenReturn(model);
		FloatingScene viewer = new FloatingScene(client);
		for (double time : new double[]{0, .2, 1, 0})
		{
			FloatingFrame frame = viewer.capture(recording, time, ReplayCamera.HOME);
			assertTrue(frame.underBridge.isEmpty());
			assertEquals(time < 1 ? 1 : 0, frame.scenery.size());
			if (time < 1) assertEquals(536, frame.scenery.get(0).height, .01);
		}
	}
}
