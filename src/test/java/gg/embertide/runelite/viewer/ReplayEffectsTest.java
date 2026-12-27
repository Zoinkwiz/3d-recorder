package gg.embertide.runelite.viewer;

import net.runelite.api.Animation;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ReplayEffectsTest
{
	private static String position(double time, int graphic)
	{
		return "{'type':'player.position','elapsed_s':" + time + ",'payload':{'osrs':{'world_x':10,"
			+ "'world_y':10,'npc_id':7,'graphic':" + graphic + ",'graphic_height':124}}}";
	}

	@Test
	public void actorEffectKeepsItsClockAndFollowsPreciseMotionWhenSeeking() throws Exception
	{
		Recording recording = ReplayActorsTest.read(position(0, -1), position(.6, 199),
			"{'type':'osrs.motion','elapsed_s':0.8,'payload':{'samples':[['player',10.5,10.5,0,0,-1,0,-1]]}}",
			position(1.2, 199),
			"{'type':'osrs.motion','elapsed_s':1.4,'payload':{'samples':[['player',11.5,10.5,0,0,-1,0,-1]]}}",
			position(1.8, -1), position(2.4, 199));
		Recording.Actor player = recording.sceneAt(0).actors.get("player");
		assertEquals(.6, player.sample(1.3).graphic.start, 0);
		assertNull(player.sample(1.8).graphic);
		assertEquals(2.4, player.sample(2.4).graphic.start, 0);
		assertNull(player.sample(.5).graphic);

		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.NPC, 7)).thenReturn(new byte[]{1, 1, 0, 9, 0});
		when(config.loadData(Definitions.SPOT, 199)).thenReturn(new byte[]{3, 0, 0, 1, (byte) 155, 2, 3, (byte) 145, 0});
		ModelData figure = mock(ModelData.class), sparks = mock(ModelData.class);
		when(client.loadModelData(9)).thenReturn(figure);
		when(client.loadModelData(411)).thenReturn(sparks);
		when(client.mergeModels(figure)).thenReturn(figure);
		when(client.mergeModels(sparks)).thenReturn(sparks);
		Model effect = FloatingSceneTest.triangle();
		Model body = FloatingSceneTest.triangle();
		when(figure.light(64, 850, -30, -50, -30)).thenReturn(body);
		when(sparks.light(64, 850, -30, -50, -30)).thenReturn(effect);
		Animation sequence = mock(Animation.class);
		when(client.loadAnimation(913)).thenReturn(sequence);
		when(sequence.getDuration()).thenReturn(2);
		when(sequence.getFrameLengths()).thenReturn(new int[]{30, 15});
		when(client.applyTransformations(eq(effect), eq(sequence), anyInt(), isNull(), eq(0))).thenReturn(effect);
		FloatingScene scene = new FloatingScene(client);
		FloatingFrame frame = scene.capture(recording, 1.3, ReplayCamera.HOME);
		// The body may exhaust the first cold capture's copy budget.
		if (frame.effects.isEmpty()) frame = scene.capture(recording, 1.3, ReplayCamera.HOME);
		assertEquals(1, frame.effects.size());
		assertEquals(frame.actors.get(0).x, frame.effects.get(0).x, 0);
		assertEquals(11.333, frame.effects.get(0).x, .001);
		assertEquals(frame.actors.get(0).height + 124, frame.effects.get(0).height, 0);
		verify(client).applyTransformations(effect, sequence, 1, null, 0);
		assertTrue(scene.capture(recording, 1.6, ReplayCamera.HOME).effects.isEmpty());
		assertEquals(1, scene.capture(recording, .7, ReplayCamera.HOME).effects.size());
		verify(client).applyTransformations(effect, sequence, 0, null, 0);
		assertTrue(scene.capture(recording, .3, ReplayCamera.HOME).effects.isEmpty());
	}

	@Test
	public void aRejoiningActorDoesNotInheritAnEarlierEffect() throws Exception
	{
		String row = "{'type':'osrs.poses','elapsed_s':%s,'payload':{'poses':[['npc:a',10,10,0,0,0,-1,-1,0,4,7,53]]}}";
		Recording recording = ReplayActorsTest.read(String.format(row, 0),
			"{'type':'osrs.poses','elapsed_s':0.6,'payload':{'poses':[]}}", String.format(row, "1.2"));
		Recording.Actor actor = recording.sceneAt(0).actors.get("npc:a");
		assertEquals(53, actor.sample(.3).graphic.height);
		assertNull(actor.sample(.8));
		assertEquals(1.2, actor.sample(1.3).graphic.start, 0);
	}

	@Test
	public void spotSequencesEndInsteadOfLooping()
	{
		Animation maya = mock(Animation.class);
		when(maya.isMayaAnim()).thenReturn(true);
		when(maya.getDuration()).thenReturn(10);
		assertEquals(9, ReplayAnimation.spotFrameAt(maya, .18));
		assertEquals(-1, ReplayAnimation.spotFrameAt(maya, .20));
		assertEquals(0, ReplayAnimation.frameAt(maya, 0, .20));
	}
}
