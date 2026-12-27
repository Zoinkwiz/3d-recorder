package gg.embertide.runelite.viewer;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ReplayPrewarmTest
{
	private static String pose(double t, int x, int plane)
	{
		return "{'type':'osrs.poses','elapsed_s':" + t + ",'payload':{'poses':[['player',"
			+ x + ",210," + plane + ",0,0,-1,-1,0,-1,-1]]}}";
	}

	@Test
	public void onlyNearbyJumpsAndPlaneChangesArePredicted() throws Exception
	{
		Recording.Scene scene = ReplayActorsTest.read(pose(0, 10, 0), pose(.6, 12, 0), pose(2.5, 210, 0),
			pose(3.1, 210, 1)).sceneAt(0);
		assertNull(FloatingScene.nextJump(scene, 0));
		assertEquals(2.5, FloatingScene.nextJump(scene, .5).t, 0);
		assertEquals(3.1, FloatingScene.nextJump(scene, 2.5).t, 0);
		assertNull(FloatingScene.nextJump(scene, 3.1));
	}

	@Test
	public void preloadsDisplacedFloorBeforeOrdinaryDestinationProps() throws Exception
	{
		Recording recording = ReplayActorsTest.read(pose(0, 10, 0), pose(1.6, 210, 0),
			"{'type':'osrs.object','elapsed_s':1.6,'payload':{'objects':["
				+ "{'id':7,'x':210,'y':210},{'id':8,'x':234,'y':210,'plane':3}]}}",
			"{'type':'osrs.ground','payload':{'plane':1,'base_x':192,'base_y':192,'bridges':[42,18],'bridge_objects':true}}");
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		List<Integer> lookups = new ArrayList<>();
		when(config.loadData(eq(Definitions.OBJECT), anyInt())).thenAnswer(call ->
		{
			lookups.add(call.getArgument(1));
			return new byte[]{0};
		});
		FloatingScene scene = new FloatingScene(client);
		scene.capture(recording, 0, ReplayCamera.HOME);
		for (int i = 0; i < 80; i++) scene.prewarm(recording, i * .02, System.nanoTime());
		assertEquals(List.of(8, 7), lookups);
	}

	@Test
	public void usesSpareTicksToFinishAnInterruptedJump() throws Exception
	{
		StringJoiner objects = new StringJoiner(",");
		for (int id = 1; id <= 16; id++)
		{
			objects.add("{'id':" + id + ",'x':" + (202 + id) + ",'y':210}");
		}
		Recording recording = ReplayActorsTest.read(pose(0, 10, 0), pose(1.6, 210, 0),
			"{'type':'osrs.object','elapsed_s':1.6,'payload':{'objects':[" + objects + "]}}");
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(eq(Definitions.OBJECT), anyInt())).thenReturn(new byte[]{0});
		FloatingScene scene = new FloatingScene(client);
		scene.capture(recording, 0, ReplayCamera.HOME);
		scene.prewarm(recording, 1.58, System.nanoTime());
		scene.capture(recording, 1.6, ReplayCamera.HOME);
		verify(config, atMost(8)).loadData(eq(Definitions.OBJECT), anyInt());
		for (int i = 1; i < 50; i++) scene.prewarm(recording, 1.6 + i * .02, System.nanoTime());
		verify(config, times(16)).loadData(eq(Definitions.OBJECT), anyInt());
	}

	@Test
	public void warmsTheDestinationAcrossTicksWithoutChangingTheVisibleFrame() throws Exception
	{
		StringJoiner objects = new StringJoiner(",");
		for (int id = 1; id <= 12; id++)
		{
			objects.add("{'id':" + id + ",'x':" + (204 + id) + ",'y':210}");
		}
		Recording recording = ReplayActorsTest.read(pose(0, 10, 0), pose(1.6, 210, 0),
			"{'type':'osrs.object','elapsed_s':1.6,'payload':{'objects':[" + objects + "]}}");
		Terrain terrain = recording.sceneAt(0).terrain;
		terrain.tile(0, 210, 210, new int[]{0, 64, 64, 64, 64, -1});
		for (int x = 210; x <= 211; x++)
		{
			for (int y = 210; y <= 211; y++) terrain.corner(0, x, y, 0);
		}
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		ModelData data = mock(ModelData.class);
		Model prop = FloatingSceneTest.triangle();
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(eq(Definitions.OBJECT), anyInt())).thenReturn(new byte[]{5, 1, 0, 9, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(prop);
		FloatingScene scene = new FloatingScene(client);
		FloatingFrame before = scene.capture(recording, 0, ReplayCamera.HOME);
		String status = scene.status();
		boolean pending = scene.pending();
		scene.prewarm(recording, 0, System.nanoTime() - 4_000_000L);
		verifyNoInteractions(config);
		scene.prewarm(recording, 0, System.nanoTime());
		verify(config, atMost(4)).loadData(eq(Definitions.OBJECT), anyInt());
		for (int i = 1; i < 80; i++)
		{
			scene.prewarm(recording, i * .02, System.nanoTime());
		}
		verify(config, times(12)).loadData(eq(Definitions.OBJECT), anyInt());
		assertEquals(status, scene.status());
		assertEquals(pending, scene.pending());
		assertTrue(before.scenery.isEmpty());
		assertTrue(scene.capture(recording, 1.5, ReplayCamera.HOME).scenery.isEmpty());
		FloatingFrame arrival = scene.capture(recording, 1.6, ReplayCamera.HOME);
		assertEquals(25, arrival.floor.size());
		assertEquals(2, arrival.floor.get(0).triangles.size());
		assertEquals(12, arrival.scenery.size());
	}
}
