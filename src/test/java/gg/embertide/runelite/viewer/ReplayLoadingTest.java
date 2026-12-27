package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ReplayLoadingTest
{
	private static final String POSE = "{'type':'osrs.poses','payload':{'poses':[['player',80,80,0,0,0,-1,-1,0,-1,-1]]}}";
	private static final String RESET = "{'type':'mccr.scene','elapsed_s':1,'payload':{}}";

	private static void paint(Terrain t, int x, int y, int plane, int texture)
	{
		t.tile(plane, x, y, new int[]{0, 64, 64, 64, 64, texture});
		for (int dx = 0; dx <= 1; dx++)
		{
			for (int dy = 0; dy <= 1; dy++) t.corner(plane, x + dx, y + dy, 0);
		}
	}

	@Test
	public void coldSeekRendersAllPatchesAndCachesAcrossSceneBoundaries() throws Exception
	{
		Recording r = ReplayActorsTest.read(POSE, RESET, POSE);
		for (int x = 64; x <= 96; x += 8)
		{
			for (int y = 64; y <= 96; y += 8) paint(r.sceneAt(0).terrain, x, y, 0, -1);
		}
		paint(r.sceneAt(1).terrain, 80, 80, 0, -1);
		FloatingScene scene = new FloatingScene(mock(Client.class));
		FloatingFrame a = scene.capture(r, 0, ReplayCamera.HOME);
		assertEquals(25, a.floor.size());
		assertTrue(a.floor.get(1).triangles.isEmpty());
		BufferedImage image = new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB);
		a.render(new ReplayRaster(), image);
		for (ReplayFloor patch : a.floor) assertEquals(2, patch.triangles.size());
		FloatingFrame b = scene.capture(r, 1, ReplayCamera.HOME);
		assertNotSame(a.floor.get(0), b.floor.get(0));
		b.render(new ReplayRaster(), image);
		assertTrue(b.floor.get(1).triangles.isEmpty());
		FloatingFrame back = scene.capture(r, .1, ReplayCamera.HOME);
		assertSame(a.floor.get(1), back.floor.get(1));
		back.render(new ReplayRaster(), image);
		assertEquals(2, back.floor.get(1).triangles.size());
		assertEquals(49, scene.capture(r, 0, ReplayCamera.HOME.zoom(4)).floor.size());
		assertEquals(25, scene.capture(r, 0, ReplayCamera.HOME).floor.size());
	}

	@Test
	public void coldPavingWaitsForCentralModelsButDoesNotWaitForever() throws Exception
	{
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(eq(Definitions.OBJECT), anyInt())).thenReturn(new byte[]{0});
		Recording r = ReplayActorsTest.read(POSE);
		Recording.Scene area = r.sceneAt(0);
		List<List<Recording.Scenery>> block = new ArrayList<>();
		area.nearby.put(Recording.Scene.block(10, 10, 0), block);
		for (int i = 0; i < 64; i++)
		{
			int x = 80 + i / 8, y = 80 + i % 8;
			area.terrain.bridge(x, y, true);
			block.add(List.of(new Recording.Scenery(0, x, y, 3, i + 1, 10, 0, 0, true)));
		}
		FloatingScene scene = new FloatingScene(client);
		for (int i = 0; i < 8; i++) assertTrue(scene.capture(r, 0, ReplayCamera.HOME).loadingGround);
		assertFalse(scene.capture(r, 0, ReplayCamera.HOME).loadingGround);
		assertTrue(scene.pending());
	}

	@Test
	public void outdoorFoliageCannotHoldBackAnOtherwiseCompleteFloor() throws Exception
	{
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(eq(Definitions.OBJECT), anyInt())).thenReturn(new byte[]{0});
		Recording r = ReplayActorsTest.read(POSE);
		Recording.Scene area = r.sceneAt(0);
		List<List<Recording.Scenery>> block = new ArrayList<>();
		area.nearby.put(Recording.Scene.block(10, 10, 0), block);
		for (int i = 0; i < 40; i++)
		{
			block.add(List.of(new Recording.Scenery(0, 80 + i / 8, 80 + i % 8, 0, i + 1, 22, 0, 2, true)));
		}
		assertFalse(new FloatingScene(client).capture(r, 0, ReplayCamera.HOME).loadingGround);
		area.terrain.instance = true;
		assertTrue(new FloatingScene(client).capture(r, 0, ReplayCamera.HOME).loadingGround);
	}

	@Test
	public void deferredPatchCollectsTexturesFromBothLayersBeforeTheWorkerRuns()
	{
		Terrain terrain = new Terrain();
		terrain.bridge(80, 81);
		paint(terrain, 80, 81, 0, 19);
		paint(terrain, 80, 81, 1, 23);
		paint(terrain, 82, 81, 0, 8);
		paint(terrain, 82, 81, 1, 42);
		ReplayFloor patch = ReplayFloor.deferred(terrain, 80, 80, 0);
		assertEquals(Set.of(8, 19, 23), patch.textures);
		patch.prepare();
		assertEquals(6, patch.triangles.size());
		assertEquals(new ReplayFloor(terrain, 80, 80, 0).textures, patch.textures);
	}

	@Test
	public void warmsAnUpcomingSceneOnlyDuringPlayback() throws Exception
	{
		Recording r = ReplayActorsTest.read(POSE, RESET, POSE,
			"{'type':'osrs.object','payload':{'objects':[{'id':3,'x':80,'y':80}]}}");
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.OBJECT, 3)).thenReturn(new byte[]{0});
		FloatingScene scene = new FloatingScene(client);
		scene.capture(r, 0, ReplayCamera.HOME);
		scene.prewarm(r, 0, System.nanoTime(), false);
		verifyNoInteractions(config);
		for (int i = 0; i < 24; i++) scene.prewarm(r, 0, System.nanoTime());
		verify(config).loadData(Definitions.OBJECT, 3);
		assertTrue(scene.capture(r, 0, ReplayCamera.HOME).scenery.isEmpty());
	}

	@Test
	public void pausedSeekMakesProgressWithoutAnotherRender() throws Exception
	{
		StringBuilder rows = new StringBuilder();
		for (int i = 1; i <= 17; i++)
		{
			if (i > 1) rows.append(',');
			rows.append("{'x':").append(74 + i).append(",'y':80,'id':").append(i).append('}');
		}
		Recording r = ReplayActorsTest.read(POSE, "{'type':'osrs.object','payload':{'objects':[" + rows + "]}}");
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(eq(Definitions.OBJECT), anyInt())).thenReturn(new byte[]{0});
		FloatingScene scene = new FloatingScene(client);
		scene.capture(r, 0, ReplayCamera.HOME);
		assertTrue(scene.pending());
		verify(config, atMost(4)).loadData(eq(Definitions.OBJECT), anyInt());
		for (int i = 0; i < 32; i++) scene.prewarm(r, 0, System.nanoTime(), false);
		verify(config, times(17)).loadData(eq(Definitions.OBJECT), anyInt());
	}

	@Test
	public void skyColourFollowsThePlayheadAndSkipsBriefReloadFlashes() throws Exception
	{
		Recording r = ReplayActorsTest.read(POSE, sky(.1, 1234), sky(.4, 0), sky(.5, 4567), sky(.8, 0));
		assertEquals(ReplayRaster.BACKGROUND, r.skyAt(0));
		assertEquals(4567, r.skyAt(.6));
		assertEquals(1234, r.skyAt(.45));
		assertEquals(0, r.skyAt(.9));
		assertEquals(1234, r.skyAt(.1));
	}

	private String sky(double t, int rgb)
	{
		return "{'type':'osrs.environment','elapsed_s':" + t + ",'payload':{'sky_color':" + rgb + "}}";
	}

	@Test
	public void textureScrollUsesReplayCyclesWithoutChangingOlderFrames()
	{
		int[] pixels = {1, 2, 3, 4};
		for (int direction = 1; direction <= 4; direction++)
		{
			ReplayMesh.Texture source = new ReplayMesh.Texture(2, pixels, direction, 1);
			ReplayMesh.Texture first = source.at(0), next = source.at(1);
			assertEquals(direction % 2 == 0 ? 2 : 3, next.sample(0, 0));
			assertEquals(1, first.sample(0, 0));
			assertEquals(1, source.at(2).sample(0, 0));
			assertSame(pixels, next.pixels);
		}
	}
}
