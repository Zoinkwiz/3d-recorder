package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class VisibleSceneryTest
{
	@Test
	public void displayedVariantsKeepTheOriginalFootprintIncludingRotation() throws Exception {
		Client client = mock(Client.class);
		IndexDataBase db = mock(IndexDataBase.class);
		ModelData data = mock(ModelData.class);
		when(client.getIndexConfig()).thenReturn(db);
		when(db.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		when(db.loadData(Definitions.OBJECT, 9)).thenReturn(new byte[]{14, 3, 15, 3, 0});
		when(db.loadData(Definitions.OBJECT, 10)).thenReturn(new byte[]{14, 2, 15, 4, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		Model prop = FloatingSceneTest.triangle();
		when(data.light(64, 768, -50, -10, -50)).thenReturn(prop);
		for (int[] row : new int[][]{{8,0,1,1},{9,0,3,3},{10,1,4,2},{10,2,2,4},{11,0,1,1}}) {
			var recording = ReplayActorsTest.read(
				"{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,0,-1,-1,0,-1,-1]]}}",
				"{'type':'osrs.object','payload':{'objects':[{'id':" + row[0] + ",'impostor_id':8,'orientation':"
					+ row[1] + ",'x':12,'y':10}]}}");
			var frame = new FloatingScene(client).capture(recording, 0, ReplayCamera.HOME);
			assertEquals(12 + row[2]*.5, frame.scenery.get(0).x, 0);
			assertEquals(10 + row[3]*.5, frame.scenery.get(0).y, 0);
		}
	}

	@Test
	public void fixedPlacementIsSharedOnlyWhileTheSameObjectIsPresent() throws Exception
	{
		Recording recording = ReplayActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,0,-1,-1,0,-1,-1]]}}",
			"{'type':'osrs.object','payload':{'objects':[{'id':8,'x':12,'y':10}]}}",
			"{'type':'osrs.object','elapsed_s':0.6,'payload':{'scope':'despawned','objects':[{'id':8,'x':12,'y':10}]}}",
			"{'type':'osrs.object','elapsed_s':1.2,'payload':{'scope':'spawned','objects':[{'id':8,'x':12,'y':10}]}}");
		Client client = mock(Client.class);
		IndexDataBase db = mock(IndexDataBase.class);
		ModelData data = mock(ModelData.class);
		Model prop = FloatingSceneTest.triangle();
		when(client.getIndexConfig()).thenReturn(db);
		when(db.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(prop);
		FloatingScene scene = new FloatingScene(client);
		FloatingFrame.Instance first = scene.capture(recording, 0, ReplayCamera.HOME).scenery.get(0);
		assertSame(first, scene.capture(recording, .1, ReplayCamera.HOME).scenery.get(0));
		assertTrue(scene.capture(recording, .8, ReplayCamera.HOME).scenery.isEmpty());
		assertNotSame(first, scene.capture(recording, 1.4, ReplayCamera.HOME).scenery.get(0));
		assertSame(first, scene.capture(recording, .2, ReplayCamera.HOME).scenery.get(0));
	}

	@Test
	public void offscreenCentreKeepsThePartOfTheTriangleInsideTheView()
	{
		ReplayMesh mesh = new ReplayMesh(FloatingSceneTest.triangle(), 128, 128);
		ReplayRaster raster = new ReplayRaster();
		BufferedImage image = new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB);
		int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		raster.reset(image, 0, 0, 90, 0, 0, 840);
		assertTrue(raster.project(384, 0, 0)[0] > 704);
		raster.mesh(new FloatingFrame.Instance(mesh, 3, 0, 0, 0), Map.of(), null, false);
		assertTrue(Arrays.stream(pixels).distinct().count() > 1);
		raster.reset(image, 0, 0, 90, 0, 0, 840);
		raster.mesh(new FloatingFrame.Instance(mesh, 0, -12, 0, 0), Map.of(), null, false);
		assertEquals(1, Arrays.stream(pixels).distinct().count());
	}
}
