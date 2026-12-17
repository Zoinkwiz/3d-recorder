package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.util.List;
import net.runelite.api.Animation;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static gg.embertide.runelite.viewer.ReplayActorsTest.read;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ReplayBoatTest
{
	private static final String PLAYER = "{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,0,-1,-1,0,0,7]]}}";

	private static String row(double t, String scope, String fields)
	{
		return "{'type':'osrs.boat','elapsed_s':" + t + ",'payload':{'boat':'boat:2','scope':'" + scope + "'" + fields + "}}";
	}

	private static String look(double t, int animation)
	{
		return row(t, "scene", ",'size_x':4,'size_y':2,'objects':["
			+ "{'x':0,'y':0,'id':8,'type':10,'plane':0},"
			+ "{'x':3,'y':1,'id':9,'impostor_id':8,'type':10,'plane':1,'animation':" + animation + "}]");
	}

	private static String pose(double t, double x, double dx, double dy)
	{
		return "{'type':'osrs.motion','elapsed_s':" + t + ",'payload':{'boats':[['boat:2'," + x + ",10.5,0," + dx + "," + dy + "]]}}";
	}

	private static Recording voyage() throws Exception
	{
		return read(PLAYER, look(.0001, 42),
			row(.0001, "ground", ",'plane':0,'tiles':[[0,0],[0,0],[0,0],[0,0]],"
				+ "'heights':[[-50,0,0],[-50,0,0],[-50,0,0],[-50,0,0],[-50,0,0]]"),
			row(.0001, "ground", ",'plane':1,'base_x':16064,'tiles':[[0,0],[[128,0,0,0],0],[0,0],[0,0]],"
				+ "'heights':[[-82,0,0],[-82,0,0],[-82,0,0],[-82,0,0],[-82,0,-8]]"),
			pose(.04, 10.5, 1, 0), pose(.64, 11.5, 0, 1),
			"{'type':'osrs.motion','elapsed_s':0.64,'payload':{'samples':[['player',10.75,10.5,0,0,-1,0,-1]]}}",
			look(.7, 43),
			pose(5, 12.5, 0, 1), row(6, "gone", ""), look(7, 44), pose(7.1, 15, 1, 0));
	}

	@Test
	public void openingPoseStationaryGapsAndReusedWorldViewIds() throws Exception
	{
		List<ReplayBoat> boats = voyage().sceneAt(0).boats.get("boat:2");
		assertEquals(2, boats.size());
		ReplayBoat first = boats.get(0);
		assertEquals(10.5, first.pose(0).x, 0);
		assertEquals(11, first.pose(.34).x, 1e-6);
		assertEquals(Math.PI / 4, first.pose(.34).heading, 1e-6);
		assertEquals(11.5, first.pose(4).x, 0);
		assertEquals(12.5, first.pose(5).x, 0);
		assertNull(first.pose(6));
		assertNull(boats.get(1).pose(6.99));
		assertEquals(15, boats.get(1).pose(7).x, 0);
		assertSame(first.looks.get(0).objects.get(0), first.looks.get(1).objects.get(0));
		assertEquals(43, first.looks.get(1).objects.get(1).animation);
		assertEquals(42, first.looks.get(0).objects.get(1).animation);
	}

	@Test
	public void headingTakesShortArcAndDelayedBoatsStayOffScreen() throws Exception
	{
		ReplayBoat boat = read(PLAYER, look(0, 1), pose(2, 10, -1, .1), pose(3, 10, -1, -.1)).sceneAt(0).boats.get("boat:2").get(0);
		assertNull(boat.pose(0));
		assertEquals(Math.PI, boat.pose(2.5).heading, 1e-6);
	}

	@Test
	public void deckAndAnimatedObjectsTurnTogetherAndCrewStandOnTheUnpaintedHull() throws Exception
	{
		Recording r = voyage();
		Client client = mock(Client.class);
		ModelData data = mock(ModelData.class);
		Model actor = FloatingSceneTest.triangle(), prop = FloatingSceneTest.triangle();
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
		when(client.applyTransformations(prop, action, 0, null, 0)).thenReturn(prop);
		FloatingScene scene = new FloatingScene(client);
		FloatingFrame frame = null;
		for (int i = 0; i < 5; i++) frame = scene.capture(r, .64, ReplayCamera.HOME);
		assertEquals(1, frame.decks.size());
		assertEquals(2, frame.decks.get(0).floor().triangles.size());
		assertEquals(2, frame.scenery.size());
		FloatingFrame.Instance cannon = frame.scenery.get(1);
		assertEquals(11, cannon.x, 1e-5);
		assertEquals(12, cannon.y, 1e-5);
		assertEquals(1536, cannon.yaw);
		assertEquals(34, cannon.height, 1e-5);
		assertEquals(32, frame.actors.get(0).height, 1e-5);
		assertTrue(Double.isNaN(frame.decks.get(0).deckHeight(10, 10)));
		verify(client, atLeastOnce()).applyTransformations(prop, action, 0, null, 0);
		assertTrue(scene.capture(r, 6, ReplayCamera.HOME).decks.isEmpty());
		assertEquals(1, scene.capture(r, 0, ReplayCamera.HOME).decks.size());
		frame.render(new ReplayRaster(), new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB));
	}

	@Test(expected = java.io.IOException.class)
	public void invalidSizeCannotAllocateUnboundedGround() throws Exception
	{
		read(PLAYER, row(0, "scene", ",'size_x':1000000,'size_y':104"));
	}
}
