package gg.embertide.runelite.viewer;

import java.util.ArrayList;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class BridgeSceneryTest
{
	// Region (1, 2), object 42 at (1, 2), (1, 3) and again at (1, 2) on the next plane.
	private static final int REGION = 1 << 8 | 2;
	private static final byte[] LOCATIONS = {43, 67, 89, 2, 89, (byte) 0x90, 0, 89, 0, 0};
	private final Client client = mock(Client.class);
	private final IndexDataBase maps = mock(IndexDataBase.class);

	@Before
	public void setup()
	{
		when(client.getRevision()).thenReturn(243);
		when(client.getIndex(5)).thenReturn(maps);
	}

	private static Recording.Scene scene(String extra, String... changes) throws Exception
	{
		return ReplayActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',65,130,0,0,0,-1,-1,0,-1,-1]]}}",
			"{'type':'osrs.object','payload':{'objects':[{'id':8,'x':68,'y':132}]}}",
			"{'type':'osrs.ground','payload':{'plane':1,'base_x':64,'base_y':128,'bridges':[1,2]" + extra + "}}",
			String.join("\n", changes))
			.sceneAt(0);
	}

	@Test
	public void legacyBridgeUsesOnlyItsLowerObjectsAndReadsTheRegionOnce() throws Exception
	{
		Recording.Scene scene = scene("");
		when(maps.loadData(REGION, 1)).thenReturn(LOCATIONS);
		BridgeScenery bridge = new BridgeScenery(client, scene, 243);
		List<List<Recording.Scenery>> tracks = bridge.tracks(8, 16, 0);
		assertEquals(2, tracks.size());
		Recording.Scenery paving = tracks.stream().map(track -> track.get(0))
			.filter(object -> object.plane == 3).findFirst().orElseThrow();
		assertEquals(42, paving.id);
		assertEquals(65, paving.x);
		assertEquals(130, paving.y);
		assertEquals(22, paving.type);
		assertEquals(1, paving.orientation);
		assertEquals(2, bridge.tracks(8, 16, 0).size());
		verify(maps).loadData(REGION, 1);
	}

	@Test
	public void unsafeOrFullyRecordedAreasNeverRequestMaps() throws Exception
	{
		Recording.Scene legacy = scene("");
		for (int revision : new int[]{0, 242})
		{
			assertEquals(1, new BridgeScenery(client, legacy, revision).tracks(8, 16, 0).size());
		}
		new BridgeScenery(client, legacy, 243).tracks(8, 16, 1);
		legacy.terrain.bridge(16385, 130, false);
		new BridgeScenery(client, legacy, 243).tracks(2048, 16, 0);
		legacy.terrain.instance = true;
		assertEquals(1, new BridgeScenery(client, legacy, 243).tracks(8, 16, 0).size());
		assertEquals(1, new BridgeScenery(client, scene(",'bridge_objects':true"), 243).tracks(8, 16, 0).size());
		verify(client, never()).getIndex(5);
	}

	@Test
	public void aRecordedDespawnKeepsItsTileEmptyWhileTheNeighbourIsRecovered() throws Exception
	{
		String object = "{'type':'osrs.object','elapsed_s':%s,'payload':{'scope':'%s',"
			+ "'objects':[{'id':99,'x':65,'y':130,'plane':3}]}}";
		Recording.Scene scene = scene("", String.format(object, 0, "baseline"), String.format(object, "0.6", "despawned"));
		scene.terrain.bridge(65, 131, false);
		when(maps.loadData(REGION, 1)).thenReturn(LOCATIONS);
		List<List<Recording.Scenery>> tracks = new BridgeScenery(client, scene, 243).tracks(8, 16, 0);
		assertEquals(3, tracks.size());
		assertTrue(tracks.stream().anyMatch(track -> track.get(0).id == 42 && track.get(0).y == 131));
		assertTrue(tracks.stream().noneMatch(track -> track.get(0).y == 130 && Recording.at(track, 1).present));
	}

	@Test
	public void displacedFloorExtendsBeyondTheUsualSceneryLimit() throws Exception
	{
		Recording recording = ReplayActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',32,32,0,0,0,-1,-1,0,-1,-1]]}}");
		Recording.Scene scene = recording.sceneAt(0);
		// Fill the central blocks with 800 tiles. The rim crosses into the next
		// block, where ordinary props should remain outside the draw distance.
		for (int i = 0; i <= 800; i++)
		{
			int x = 16 + i % 40, y = i == 800 ? 56 : 16 + i / 40;
			scene.terrain.bridge(x, y, true);
			for (int dx = 0; dx <= 1; dx++)
			{
				for (int dy = 0; dy <= 1; dy++) scene.terrain.corner(0, x + dx, y + dy, -240);
			}
			long key = Recording.Scene.block(x >> 3, y >> 3, 0);
			scene.nearby.computeIfAbsent(key, ignored -> new ArrayList<>())
				.add(List.of(new Recording.Scenery(0, x, y, 3, 8, 10, 0, 0, true)));
			if (i == 800) scene.nearby.get(key).add(List.of(new Recording.Scenery(0, x, y, 0, 9, 10, 0, 0, true)));
		}
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		ModelData data = mock(ModelData.class);
		Model paving = FloatingSceneTest.triangle();
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(paving);
		FloatingFrame frame = new FloatingScene(client).capture(recording, 0, ReplayCamera.HOME);
		assertEquals(801, frame.underBridge.size());
		assertEquals(56.5, frame.underBridge.get(800).y, 0);
		verify(config, never()).loadData(Definitions.OBJECT, 9);
	}

	@Test
	public void truncatedOrMissingLocationsLeaveOnlyTheRecordedObjects() throws Exception
	{
		Recording.Scene scene = scene("");
		when(maps.loadData(REGION, 1)).thenReturn(new byte[]{43, 67, 89, (byte) 0x90})
			.thenReturn(null).thenThrow(new IllegalStateException());
		for (int i = 0; i < 3; i++)
		{
			List<List<Recording.Scenery>> tracks = new BridgeScenery(client, scene, 243).tracks(8, 16, 0);
			assertEquals(1, tracks.size());
			assertEquals(8, tracks.get(0).get(0).id);
		}
	}
}
