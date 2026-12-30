package gg.embertide.runelite.viewer;

import gg.embertide.runelite.GroundRows;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import net.runelite.api.Animation;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import net.runelite.api.TextureProvider;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class FloatingSceneTest
{
	private static Recording read() throws Exception
	{
		String data = "{\"type\":\"mccr.header\",\"format\":\"mccr/0.1\",\"game\":\"osrs\"}\n"
			+ "{\"type\":\"osrs.poses\",\"payload\":{\"poses\":[[\"player\",3200,3200,0,0,0,42,-1,0,0,7]]}}\n"
			+ "{\"type\":\"osrs.object\",\"payload\":{\"objects\":[{\"id\":8,\"x\":3203,\"y\":3200}]}}\n"
			+ "{\"type\":\"osrs.object\",\"elapsed_s\":0.6,\"payload\":{\"scope\":\"despawned\",\"objects\":[{\"id\":8,\"x\":3203,\"y\":3200}]}}\n"
			+ "{\"type\":\"mccr.scene\",\"elapsed_s\":120,\"payload\":{\"dimension\":\"osrs:instance\"}}\n"
			+ "{\"type\":\"osrs.poses\",\"elapsed_s\":120,\"payload\":{\"poses\":[[\"player\",3200,3200,1,0,0,-1,-1,0,0,7]]}}\n";
		return new RecordingReader(TestJson.GSON).read(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
	}

	static Model triangle()
	{
		Model model = mock(Model.class);
		when(model.getVerticesCount()).thenReturn(3);
		when(model.getVerticesX()).thenReturn(new float[]{-65, 0, 65});
		when(model.getVerticesY()).thenReturn(new float[]{0, -210, 0});
		when(model.getVerticesZ()).thenReturn(new float[]{0, 0, 0});
		when(model.getFaceCount()).thenReturn(1);
		when(model.getFaceIndices1()).thenReturn(new int[]{0});
		when(model.getFaceIndices2()).thenReturn(new int[]{2});
		when(model.getFaceIndices3()).thenReturn(new int[]{1});
		when(model.getFaceColors1()).thenReturn(new int[]{960});
		when(model.getFaceColors2()).thenReturn(new int[]{950});
		when(model.getFaceColors3()).thenReturn(new int[]{940});
		return model;
	}

	private static void tile(Recording.Scene scene, int texture)
	{
		scene.terrain.tile(0, 3200, 3200, new int[]{0, 64, 70, 75, 66, texture});
		for (int x = 3200; x <= 3201; x++)
		{
			for (int y = 3200; y <= 3201; y++)
			{
				scene.terrain.corner(0, x, y, -100);
			}
		}
	}

	private static int[] pixels(FloatingFrame frame)
	{
		BufferedImage image = new BufferedImage(ReplayRaster.WIDTH, ReplayRaster.HEIGHT, BufferedImage.TYPE_INT_RGB);
		frame.render(new ReplayRaster(), image);
		return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
	}

	@Test
	public void movingPlayerKeepsAModelWhenAnActionSwapsBothHands() throws Exception
	{
		Recording recording = ReplayActorsTest.read(
			"{'type':'osrs.appearance','payload':{'equipment_ids':[256,0,0,3451,0,0]}}",
			"{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,0,-1,1210,0,-1,-1]]}}",
			"{'type':'osrs.motion','payload':{'samples':[['player',10.5,10.5,0,0,-1,0,1210]]}}",
			"{'type':'osrs.motion','elapsed_s':0.4,'payload':{'samples':[['player',11.5,10.5,0,0,1248,0,1210]]}}",
			"{'type':'osrs.motion','elapsed_s':0.8,'payload':{'samples':[['player',12.5,10.5,0,0,-1,0,813]]}}");
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.KIT, 0)).thenReturn(new byte[]{2, 1, 0, 9, 0});
		when(config.loadData(Definitions.ITEM, 1403)).thenReturn(new byte[]{23, 0, 10, 0, 0});
		when(config.loadData(Definitions.ITEM, 1511)).thenReturn(new byte[]{23, 0, 11, 0, 0});
		when(config.loadData(Definitions.ITEM, 946)).thenReturn(new byte[]{23, 0, 12, 0, 0});
		ModelData data = mock(ModelData.class);
		when(client.loadModelData(anyInt())).thenReturn(data);
		when(client.mergeModels(any(ModelData[].class))).thenReturn(data);
		Model actor = triangle();
		when(data.light(64, 850, -30, -50, -30)).thenReturn(actor);
		Animation action = mock(Animation.class), run = mock(Animation.class);
		when(client.loadAnimation(1210)).thenReturn(run);
		when(client.loadAnimation(1248)).thenReturn(action);
		when(action.getLeftHandItem()).thenReturn(1511);
		when(action.getRightHandItem()).thenReturn(946);
		when(client.applyTransformations(actor, null, 0, run, 0)).thenReturn(actor);
		when(client.applyTransformations(actor, action, 0, run, 0)).thenReturn(actor);
		FloatingScene scene = new FloatingScene(client);
		assertEquals(1, scene.capture(recording, .2, ReplayCamera.HOME).actors.size());
		FloatingFrame running = scene.capture(recording, .6, ReplayCamera.HOME);
		assertEquals(1, running.actors.size());
		assertEquals(12, running.actors.get(0).x, .001);
		verify(client).loadModelData(11);
		verify(client).loadModelData(12);
		// Loading both hand models can spend the first frame's 3 ms copy budget.
		assertEquals(1, scene.capture(recording, .6, ReplayCamera.HOME).actors.size());
		verify(client).applyTransformations(actor, action, 0, run, 0);
		assertEquals(1, scene.capture(recording, .9, ReplayCamera.HOME).actors.size());
		assertEquals(3451, recording.appearance("player", .9).equipment[3]);
	}

	@Test
	public void missingHandModelDoesNotHideThePlayerAndClearedHandsStayEmpty()
	{
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.KIT, 0)).thenReturn(new byte[]{2, 1, 0, 9, 0});
		when(config.loadData(Definitions.ITEM, 3190)).thenReturn(new byte[]{23, 0, 10, 0, 0});
		ModelData data = mock(ModelData.class);
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		Model bare = triangle();
		when(data.light(64, 850, -30, -50, -30)).thenReturn(bare);
		CacheModels models = new CacheModels(client);
		Recording.Appearance appearance = new Recording.Appearance(0, new int[]{256, 0, 0, 5238, 0, 0}, new int[0], false, -1);
		models.beginTick(5);
		assertSame(bare, models.actor(appearance, -1, null));
		verify(client).loadModelData(10);

		// An action that actually clears the hand must not fetch the recorded weapon.
		Animation action = mock(Animation.class);
		when(action.getLeftHandItem()).thenReturn(-1);
		when(action.getRightHandItem()).thenReturn(-512);
		CacheModels cleared = new CacheModels(client);
		cleared.beginTick(5);
		assertSame(bare, cleared.actor(appearance, -1, action));
		verify(client, times(1)).loadModelData(10);
	}

	@Test
	public void snapshotsPosedModelsAndSeeksAcrossSceneryChangesAndScenes() throws Exception
	{
		Client client = mock(Client.class);
		ModelData data = mock(ModelData.class);
		Model actor = triangle(), scratch = triangle(), prop = triangle();
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.NPC, 7)).thenReturn(new byte[]{1, 1, 0, 9, 0});
		when(config.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 850, -30, -50, -30)).thenReturn(actor);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(prop);
		Animation action = mock(Animation.class);
		when(client.loadAnimation(42)).thenReturn(action);
		when(client.applyTransformations(actor, action, 0, null, 0)).thenReturn(scratch);
		Recording recording = read();
		tile(recording.scenes.get(0), -1);
		FloatingScene scene = new FloatingScene(client);
		FloatingFrame frame = scene.capture(recording, 0, ReplayCamera.HOME);
		assertEquals(1, frame.actors.size());
		assertEquals(100, frame.actors.get(0).height, 0);
		int[] original = pixels(frame);
		assertTrue(Arrays.stream(original).distinct().count() > 10);
		Arrays.fill(scratch.getVerticesX(), 1234);
		Arrays.fill(scratch.getFaceColors1(), 0);
		assertArrayEquals(original, pixels(frame));
		assertEquals(0, scene.capture(recording, 1, ReplayCamera.HOME).scenery.size());
		assertEquals(1, scene.capture(recording, 0, ReplayCamera.HOME).scenery.size());
		FloatingFrame next = scene.capture(recording, 120, ReplayCamera.HOME);
		assertTrue(next.floor.isEmpty());
		assertTrue(next.scenery.isEmpty());
		assertEquals(1, next.actors.size());
		assertEquals(0, next.actors.get(0).height, 0);
		assertEquals(1, scene.capture(recording, 0, ReplayCamera.HOME).scenery.size());
		verify(client, never()).registerRuneLiteObject(any());
	}

	@Test
	public void bridgeEdgesUseTheDeckForBothRowsAndLeaveTheRiverBelow()
	{
		Recording.Scene scene = new Recording.Scene(0, "osrs:surface");
		Terrain terrain = scene.terrain;
		for (int x = 62; x <= 64; x++)
		{
			for (int y = 61; y <= 64; y++)
			{
				terrain.corner(0, x, y, 0);
				terrain.corner(1, x, y, x == 63 ? -152 : -160);
			}
		}
		for (int y = 62; y <= 63; y++)
		{
			terrain.bridge(63, y);
			terrain.tile(1, 63, y, new int[]{0, 64, 64, 64, 64, -1});
			assertArrayEquals(new double[]{152, 160, 160, 152}, terrain.tile(63, y, 0).heights, 0);
		}
		assertEquals(156, scene.height(63.5, 62.5, 0), 0);
		assertEquals(156, scene.height(63.5, 63.5, 0), 0);
		assertEquals(158, scene.height(63.75, 63.9, 0), .001);
		assertEquals(0, scene.height(62.5, 62.5, 0), 0);
		assertEquals(0, scene.height(63.5, 61.5, 0), 0);
	}

	@Test
	public void bridgePavingUsesTheLowerFloorAndLeavesOtherTopStoreysAlone() throws Exception
	{
		// The Grand Exchange has paving on the displaced ground, 56 units below the player.
		String rest = ",0".repeat(GroundRows.SIZE - 1);
		Recording recording = ReplayActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,0,-1,-1,0,0,-1]]}}",
			"{'type':'osrs.object','payload':{'objects':[{'id':8,'x':10,'y':10,'plane':3,'type':10},"
				+ "{'id':8,'x':11,'y':10,'plane':3,'type':10}]}}",
			"{'type':'osrs.ground','payload':{'base_x':10,'base_y':10,'plane':0,'heights':[[-240,0],[-240,0]],"
				+ "'tiles':[[[38,0,0,0]" + rest + "]]}}",
			"{'type':'osrs.ground','payload':{'base_x':10,'base_y':10,'plane':1,'bridges':[0,0],'heights':[[-296,0],[-296,0]],"
				+ "'tiles':[[[" + GroundRows.HIDDEN + ",0,0,0]" + rest + "]]}}");
		Recording.Scene scene = recording.sceneAt(0);
		assertEquals(296, scene.height(10.5, 10.5, 0), 0);
		assertEquals(1, scene.nearby.get(Recording.Scene.block(1, 1, 3)).size());
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		ModelData data = mock(ModelData.class);
		Model paving = triangle();
		when(paving.getVerticesX()).thenReturn(new float[]{-128, 0, 128});
		when(paving.getVerticesY()).thenReturn(new float[]{-52, -52, -52});
		when(paving.getVerticesZ()).thenReturn(new float[]{-128, 128, -128});
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(paving);
		FloatingFrame frame = new FloatingScene(client).capture(recording, 0, ReplayCamera.HOME);
		assertEquals(1, frame.objectCount());
		assertEquals(10.5, frame.underBridge.get(0).x, 0);
		assertEquals(240, frame.underBridge.get(0).height, 0);
		// An empty actor contributes only its shadow. The paving must receive it.
		int[] lit = pixels(frame);
		frame.actors.add(new FloatingFrame.Instance(new ReplayMesh(mock(Model.class), 128, 128), 10.5, 10.5, 296, 0));
		assertFalse(Arrays.equals(lit, pixels(frame)));
	}

	@Test
	public void undersideOfSceneryDoesNotPaintBlackOverASlope()
	{
		// A bush has two downward-facing triangles at its base. The downhill side pokes out of the ground.
		Model base = triangle();
		when(base.getVerticesX()).thenReturn(new float[]{128, 128, -128, -128});
		when(base.getVerticesY()).thenReturn(new float[4]);
		when(base.getVerticesZ()).thenReturn(new float[]{128, -128, -128, 128});
		when(base.getVerticesCount()).thenReturn(4);
		when(base.getFaceCount()).thenReturn(2);
		when(base.getFaceIndices1()).thenReturn(new int[]{0, 0});
		when(base.getFaceIndices2()).thenReturn(new int[]{1, 2});
		when(base.getFaceIndices3()).thenReturn(new int[]{2, 3});
		when(base.getFaceColors1()).thenReturn(new int[]{2, 2});
		when(base.getFaceColors2()).thenReturn(new int[]{2, 2});
		when(base.getFaceColors3()).thenReturn(new int[]{2, 2});
		FloatingFrame frame = new FloatingFrame(0, 0, 0, ReplayCamera.HOME, Collections.emptyMap(), .8);
		int[] empty = pixels(frame);
		frame.scenery.add(new FloatingFrame.Instance(new ReplayMesh(base, 128, 128), 0, 0, 0, 0));
		assertArrayEquals(empty, pixels(frame));
		when(base.getFaceIndices2()).thenReturn(new int[]{2, 3});
		when(base.getFaceIndices3()).thenReturn(new int[]{1, 2});
		frame.scenery.set(0, new FloatingFrame.Instance(new ReplayMesh(base, 128, 128), 0, 0, 0, 0));
		assertFalse(Arrays.equals(empty, pixels(frame)));
	}

	@Test
	public void bridgePlanksFollowTheBankSlopeOverVisibleWater() throws Exception
	{
		Recording recording = ReplayActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,0,-1,-1,0,0,-1]]}}",
			"{'type':'osrs.object','payload':{'objects':[{'id':8,'x':10,'y':10,'kind':2,'type':22}]}}");
		Terrain terrain = recording.scenes.get(0).terrain;
		terrain.bridge(10, 10);
		terrain.tile(0, 10, 10, new int[]{0, 64, 64, 64, 64, 1});
		int hidden = GroundRows.HIDDEN;
		terrain.tile(1, 10, 10, new int[]{0, hidden, hidden, hidden, hidden, -1});
		for (int x = 10; x <= 11; x++)
		{
			for (int y = 10; y <= 11; y++)
			{
				terrain.corner(0, x, y, 0);
				terrain.corner(1, x, y, x == 10 ? -80 : -144);
			}
		}
		ReplayFloor river = new ReplayFloor(terrain, 8, 8, 0);
		assertEquals(2, river.triangles.size());
		for (ReplayFloor.Triangle face : river.triangles)
		{
			assertEquals(1, face.texture);
			for (float[] point : face.points) assertEquals(0, point[2], 0);
		}
		assertTrue(new ReplayFloor(terrain, 8, 8, 1).triangles.isEmpty());

		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		ModelData data = mock(ModelData.class);
		Model prop = triangle();
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{1, 1, 0, 9, 22, 21, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(prop);
		FloatingFrame frame = new FloatingScene(client).capture(recording, 0, ReplayCamera.HOME);
		assertEquals(1, frame.scenery.size());
		FloatingFrame.Instance plank = frame.scenery.get(0);
		assertEquals(80, plank.ground(-64, 0), 0);
		assertEquals(112, plank.ground(0, 0), 0);
		assertEquals(144, plank.ground(64, 0), 0);
	}

	@Test
	public void recordedFloorUsesPrivateTexturePixelsAndCameraProjection() throws Exception
	{
		Recording recording = read();
		tile(recording.scenes.get(0), 5);
		Client client = mock(Client.class);
		TextureProvider textures = mock(TextureProvider.class);
		when(client.getTextureProvider()).thenReturn(textures);
		when(textures.getBrightness()).thenReturn(.8);
		int[] rgb = new int[64 * 64];
		Arrays.fill(rgb, 0x00ff00);
		when(textures.load(5)).thenReturn(rgb);
		FloatingScene scene = new FloatingScene(client);
		FloatingFrame frame = scene.capture(recording, 0, ReplayCamera.HOME);
		assertEquals(2, frame.floor.get(0).triangles.size());
		Arrays.fill(rgb, 0xff0000);
		int[] original = pixels(frame);
		assertTrue(Arrays.stream(original).anyMatch(pixel -> (pixel & 0xff00ff) == 0 && pixel != 0));
		assertFalse(Arrays.equals(original, pixels(scene.capture(recording, 0, ReplayCamera.HOME.drag(123, 15, false)))));
	}

	@Test
	public void animationUpdatesCannotStarveNewActorsOrScenery() throws Exception
	{
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		ModelData data = mock(ModelData.class);
		Model actor = triangle(), prop = triangle();
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.NPC, 7)).thenReturn(new byte[]{1, 1, 0, 9, 0});
		when(config.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 850, -30, -50, -30)).thenReturn(actor);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(prop);
		Animation action = mock(Animation.class);
		when(action.getDuration()).thenReturn(50);
		when(action.isMayaAnim()).thenReturn(true);
		when(client.loadAnimation(42)).thenReturn(action);
		when(client.applyTransformations(eq(actor), eq(action), anyInt(), isNull(), eq(0))).thenReturn(actor);
		Recording recording = read();
		Recording.Scene first = recording.scenes.get(0);
		for (int i = 1; i < 18; i++)
		{
			Recording.Actor extra = new Recording.Actor("npc" + i);
			extra.poses.add(new Recording.Sample(0, 3200 + i, 3200, 0, 0, 42, i, -1, 7));
			first.actors.put(extra.id, extra);
		}
		FloatingScene scene = new FloatingScene(client);
		FloatingFrame result = null;
		for (int tick = 0; tick < 22; tick++)
		{
			result = scene.capture(recording, tick * .02, ReplayCamera.HOME);
		}
		assertEquals(18, result.actors.size());
		assertEquals(1, result.scenery.size());
	}

	@Test
	public void changingOpacityRebuildsFacesWithoutMutatingEarlierFrames()
	{
		Model model = triangle();
		byte[] alpha = new byte[]{0};
		when(model.getFaceTransparencies()).thenReturn(alpha);
		ReplayMesh first = new ReplayMesh(model, 128, 128);
		alpha[0] = (byte) 255;
		ReplayMesh next = new ReplayMesh(model, 128, 128, first);
		assertEquals(1, first.faceCount());
		assertEquals(0, next.faceCount());
	}

	@Test
	public void depthIsIndependentOfSubmissionOrder()
	{
		FloatingFrame frame = new FloatingFrame(0, 0, 0, ReplayCamera.HOME, Collections.emptyMap(), .8);
		Model red = triangle(), blue = triangle();
		for (int[] colors : new int[][]{blue.getFaceColors1(), blue.getFaceColors2(), blue.getFaceColors3()})
		{
			colors[0] = 42000;
		}
		frame.actors.add(new FloatingFrame.Instance(new ReplayMesh(red, 128, 128), 0, 0, 0, 0));
		frame.actors.add(new FloatingFrame.Instance(new ReplayMesh(blue, 128, 128), 0, -.25, 0, 0));
		int[] first = pixels(frame);
		Collections.reverse(frame.actors);
		assertArrayEquals(first, pixels(frame));
		frame.actors.remove(0);
		assertFalse(Arrays.equals(first, pixels(frame)));
	}

	@Test
	public void recessedEmblemWinsOnItsOwnCapeButStaysBehindOtherGeometry()
	{
		// The Fishing cape's cloth is priority 5. The icon is priority 6 and two units inside it.
		Model model = triangle();
		when(model.getVerticesCount()).thenReturn(6);
		when(model.getVerticesX()).thenReturn(new float[]{-65, 0, 65, -65, 0, 65});
		when(model.getVerticesY()).thenReturn(new float[]{0, -210, 0, 0, -210, 0});
		when(model.getVerticesZ()).thenReturn(new float[]{0, 0, 0, 2, 2, 2});
		when(model.getFaceCount()).thenReturn(2);
		when(model.getFaceIndices1()).thenReturn(new int[]{3, 0});
		when(model.getFaceIndices2()).thenReturn(new int[]{5, 2});
		when(model.getFaceIndices3()).thenReturn(new int[]{4, 1});
		when(model.getFaceColors1()).thenReturn(new int[]{42000, 960});
		when(model.getFaceColors2()).thenReturn(new int[]{42000, 960});
		when(model.getFaceColors3()).thenReturn(new int[]{42000, 960});
		byte[] priorities = {6, 5};
		when(model.getFaceRenderPriorities()).thenReturn(priorities);
		ReplayMesh cape = new ReplayMesh(model, 128, 128);
		priorities[0] = 5;
		ReplayMesh plain = new ReplayMesh(model, 128, 128);
		assertEquals(6, cape.priority(0));
		assertEquals(5, cape.lowestPriority);
		FloatingFrame frame = new FloatingFrame(0, 0, 0, ReplayCamera.HOME, Collections.emptyMap(), .8);
		int centre = ReplayRaster.WIDTH * (ReplayRaster.HEIGHT / 2) + ReplayRaster.WIDTH / 2;
		frame.actors.add(new FloatingFrame.Instance(plain, 0, 0, 0, 0));
		int cloth = pixels(frame)[centre];
		frame.actors.set(0, new FloatingFrame.Instance(cape, 0, 0, 0, 0));
		assertNotEquals(cloth, pixels(frame)[centre]);
		when(model.getFaceColors1()).thenReturn(new int[]{42000, 42000});
		when(model.getFaceColors2()).thenReturn(new int[]{42000, 42000});
		when(model.getFaceColors3()).thenReturn(new int[]{42000, 42000});
		frame.actors.set(0, new FloatingFrame.Instance(new ReplayMesh(model, 128, 128), 0, 0, 0, 0));
		int icon = pixels(frame)[centre];
		frame.actors.set(0, new FloatingFrame.Instance(cape, 0, 0, 0, 0));
		assertEquals(icon, pixels(frame)[centre]);
		frame.actors.add(new FloatingFrame.Instance(plain, 0, -.001, 0, 0));
		assertEquals(cloth, pixels(frame)[centre]);
		Collections.reverse(frame.actors);
		assertEquals(cloth, pixels(frame)[centre]);
	}

	@Test
	public void coplanarDecorationsAndNativeFaceBiasWinWithoutMovingTheModel()
	{
		Model rug = triangle();
		when(rug.getFaceColors1()).thenReturn(new int[]{42000});
		when(rug.getFaceColors2()).thenReturn(new int[]{42000});
		when(rug.getFaceColors3()).thenReturn(new int[]{42000});
		FloatingFrame frame = new FloatingFrame(0, 0, 0, ReplayCamera.HOME, Collections.emptyMap(), .8);
		frame.actors.add(new FloatingFrame.Instance(new ReplayMesh(triangle(), 128, 128), 0, 0, 0, 0));
		int[] ground = pixels(frame);
		frame.scenery.add(new FloatingFrame.Instance(new ReplayMesh(rug, 128, 128), 0, 0, 0, 0, true, false, null));
		int[] lifted = pixels(frame);
		assertFalse(Arrays.equals(ground, lifted));
		when(rug.getFaceBias()).thenReturn(new byte[]{3});
		frame.scenery.set(0, new FloatingFrame.Instance(new ReplayMesh(rug, 128, 128), 0, 0, 0, 0));
		assertArrayEquals(lifted, pixels(frame));
	}

	@Test
	public void slowFramesNeverAccumulateInTheWorkerQueue() throws Exception
	{
		AtomicReference<Runnable> task = new AtomicReference<>();
		FloatingOverlay overlay = new FloatingOverlay(() -> new java.awt.Dimension(800, 600), mock(Viewer.class));
		FloatingPlayer player = new FloatingPlayer(mock(Client.class), overlay, next -> assertTrue(task.compareAndSet(null, next)));
		Recording recording = read();
		PlaybackClock clock = new PlaybackClock();
		clock.load(recording.duration, 0);
		player.draw(recording, clock);
		clock.seek(120, 0);
		player.draw(recording, clock);
		task.getAndSet(null).run();
		player.draw(recording, clock);
		assertNotNull(task.get());
		overlay.close();
		task.get().run();
		assertNull(overlay.render(null));
	}
}
