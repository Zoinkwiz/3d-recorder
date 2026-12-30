package gg.embertide.runelite.viewer;

import gg.embertide.runelite.GroundRows;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class SnapshotTerrainTest
{
	private static final String PLAYER = "{'type':'osrs.poses','payload':{'poses':[['player',3162,3484,0,0,0,-1,-1,0,0,-1]]}}";
	private static final String SAMPLE = "{'type':'mccr.spatial_snapshot','payload':{'cells':"
		+ "[[3162,2,-3484,'osrs:underlay:49'],[3163,2,-3484,'osrs:underlay:49'],[3164,2,-3484,'osrs:underlay:49']]}}";

	private static Recording.Scene mixed(boolean bridge) throws Exception
	{
		String rest = ",0".repeat(GroundRows.SIZE - 1);
		String hidden = "[" + GroundRows.HIDDEN + ",0,0,0]";
		// Lower paving at the GE, missing a tile beside valid and explicitly hidden paint.
		String row = "{'type':'osrs.ground','payload':{'base_x':3162,'base_y':3484,'plane':0,"
			+ "'heights':[[-240,0],[-248,0],[-248,0],[-248,0]],"
			+ "'tiles':[[0" + rest + "],[[31,0,0,0]" + rest + "],[" + hidden + rest + "]]}}";
		String deck = "{'type':'osrs.ground','payload':{'base_x':3162,'base_y':3484,'plane':1,"
			+ "'bridges':[0,0],'heights':[[-296,0],[-296,0]],'tiles':[[" + hidden + rest + "]]}}";
		return (bridge ? ReplayActorsTest.read(PLAYER, SAMPLE, row, deck) : ReplayActorsTest.read(PLAYER, SAMPLE, row)).sceneAt(0);
	}

	@Test
	public void namedSamplesAloneStillSupportOlderRecordings() throws Exception
	{
		Recording.Scene scene = ReplayActorsTest.read(PLAYER, SAMPLE).sceneAt(0);
		assertEquals(3, SnapshotTerrain.build(scene, id -> Definitions.underlay(new byte[]{1,90,60,30,0}), id -> null));
		assertEquals(6, new ReplayFloor(scene.terrain, 3160, 3480, 0).triangles.size());
		assertEquals(256, scene.height(3162.5, 3484.5, 0), 0);
	}

	@Test
	public void doesNotInventAnUnrecordedFloor() throws Exception
	{
		for (String reason : new String[]{"instance", "truncated", "missing heights", "missing definition", "hidden overlay", "no sample"})
		{
			Recording.Scene scene = mixed(false);
			switch (reason)
			{
				case "instance": scene.terrain.instance = true; break;
				case "truncated": scene.terrain.truncated = true; break;
				case "missing heights": scene.terrain.corner(0, 3162, 3484, Integer.MIN_VALUE); break;
				case "no sample": scene.ground.remove(Recording.groundKey(3162,3484,0)); break;
				case "hidden overlay":
					scene.ground.put(Recording.groundKey(3162,3484,0), new Recording.Ground(3162,3484,0,256,"osrs:overlay:1"));
					break;
			}
			assertEquals(reason, 0, SnapshotTerrain.build(scene,
				id -> reason.equals("missing definition") ? null : Definitions.underlay(new byte[]{1,90,60,30,0}),
				id -> Definitions.overlay(new byte[]{1,-1,0,-1,0})));
			assertNull(reason, scene.terrain.physicalTile(3162,3484,0));
			assertFalse(reason, scene.terrain.sampled);
		}
	}

	@Test
	public void incompleteFloorUsesOnlyRecordedMaterialsAndPreservesBothBridgeLevels() throws Exception
	{
		for (boolean bridge : new boolean[]{false, true})
		{
			Recording.Scene scene = mixed(bridge);
			Client client = mock(Client.class);
			IndexDataBase config = mock(IndexDataBase.class);
			when(client.getIndexConfig()).thenReturn(config);
			when(config.loadData(Definitions.UNDERLAY, 48)).thenReturn(new byte[]{1, 90, 60, 30, 0});
			int[] edge = scene.terrain.tile(3163, 3484, 0).entry;
			assertEquals(2, new ReplayFloor(scene.terrain, 3160, 3480, 0).triangles.size());
			CacheModels models = new CacheModels(client);
			models.snapshotGround(scene);
			assertEquals(4, new ReplayFloor(scene.terrain, 3160, 3480, 0).triangles.size());
			assertTrue(scene.terrain.sampled);
			assertSame(edge, scene.terrain.tile(3163, 3484, 0).entry);
			assertEquals(GroundRows.HIDDEN, scene.terrain.tile(3164, 3484, 0).entry[1]);
			assertArrayEquals(new double[]{240,248,248,240}, scene.terrain.physicalTile(3162,3484,0).heights, 0);
			assertEquals(bridge ? 296 : 244, scene.height(3162.5,3484.5,0), 0);
			if (bridge) assertEquals(GroundRows.HIDDEN, scene.terrain.tile(3162,3484,0).entry[1]);
			int[] recovered = scene.terrain.physicalTile(3162,3484,0).entry;
			models.snapshotGround(scene);
			assertSame(recovered, scene.terrain.physicalTile(3162,3484,0).entry);
		}
	}
}
