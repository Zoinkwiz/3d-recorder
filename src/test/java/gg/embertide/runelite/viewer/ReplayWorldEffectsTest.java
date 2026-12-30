package gg.embertide.runelite.viewer;

import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ReplayWorldEffectsTest
{
	private static final String ORIGIN = "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}";
	private static final String SHOT = "{'type':'osrs.projectile','payload':{'graphic':199,'from':[10,10,0],"
		+ "'to':[13,10,0],'start_in':0.25,'end_in':1.25,'start_height':80,'end_height':80,'start_pos':128,'slope':32}}";
	private static final String SPARKS = "{'type':'osrs.graphics','payload':{'spawn':[[1,199,10.5,11.5,0,296,3]]}}";

	@Test
	public void projectedArcCoversOnlyTheFlightWithLeadAndPitch() throws Exception
	{
		Recording.Scene scene = ReplayActorsTest.read(ORIGIN, SHOT).sceneAt(0);
		ReplayWorldEffects.Event shot = scene.effects.slots.get(0).get(0);
		assertNull(shot.at(scene, null, 0, .249));
		assertNull(shot.at(scene, null, 0, 1.25));
		assertNull(shot.at(scene, null, 1, .75));
		ReplayWorldEffects.Place initial = shot.at(scene, null, 0, .25);
		assertEquals(11.5, initial.x, .001);
		assertEquals(80, initial.height, .001);
		assertEquals(1536, initial.yaw);
		assertEquals(256, initial.pitch);
		ReplayWorldEffects.Place middle = shot.at(scene, null, 0, .75);
		assertEquals(144, middle.height, .001);
		assertEquals(12.5, middle.x, .001);
		assertEquals(0, middle.pitch);
		assertTrue(shot.at(scene, null, 0, 1.2).pitch < 0);
	}

	@Test
	public void trackedTargetMovesAndMissingTargetUsesRecordedTile() throws Exception
	{
		String tracking = SHOT.replace("'to':", "'target':'player','to':");
		String fallback = SHOT.replace("'to':", "'target':'absent','to':");
		Recording.Scene scene = ReplayActorsTest.read(ORIGIN, tracking, fallback,
			"{'type':'osrs.motion','elapsed_s':0.75,'payload':{'samples':[['player',15.5,10.5,0,0,-1,0,-1]]}}").sceneAt(0);
		assertEquals(2, scene.effects.slots.size());
		assertEquals(13.5, scene.effects.slots.get(0).get(0).at(scene, null, 0, .75).x, .001);
		assertEquals(12.5, scene.effects.slots.get(1).get(0).at(scene, null, 0, .75).x, .001);
	}

	@Test
	public void graphicsRespectKeyLifetimesAndSceneChangesOnSeek() throws Exception
	{
		Recording recording = ReplayActorsTest.read(ORIGIN, SPARKS,
			"{'type':'osrs.graphics','elapsed_s':0.4,'payload':{'end':[1]}}",
			SPARKS.replace("[1,199", "[2,199"), "{'type':'mccr.scene','elapsed_s':0.5}", ORIGIN);
		assertTrue(recording.sceneAt(.5).effects.slots.isEmpty());
		Recording.Scene scene = recording.sceneAt(.2);
		assertEquals(1, scene.effects.slots.size());
		ReplayWorldEffects.Event spark = Recording.at(scene.effects.slots.get(0), .2);
		assertEquals(3, spark.frame);
		assertNull(spark.at(scene, null, 0, .4));
		assertEquals(296, spark.at(scene, null, 0, .2).height, 0);
		assertNotSame(spark, Recording.at(scene.effects.slots.get(0), .4));
	}

	@Test
	public void invalidIntervalsAndInvalidGraphicsAreSkippedAndWorkIsCapped() throws Exception
	{
		Recording.Scene scene = ReplayActorsTest.read(ORIGIN, SHOT.replace("1.25", "0.1"),
			SHOT.replace("1.25", "31.5"), SHOT.replace("1.25", "1e1000"),
			SHOT.replace("[13,10,0]", "[1,2,4]"), SPARKS.replace("296", "1e1000")).sceneAt(0);
		assertTrue(scene.effects.slots.isEmpty());
		String[] many = new String[72];
		java.util.Arrays.fill(many, SHOT);
		many[0] = ORIGIN;
		assertEquals(64, ReplayActorsTest.read(many).sceneAt(0).effects.slots.size());
	}

	private static String spell(int graphic, double start, double end, String target) {
		return "{'type':'osrs.projectile','payload':{'graphic':" + graphic + ",'target':'" + target
			+ "','from':[10,10,0],'to':[13,10,0],'start_in':" + start + ",'end_in':" + end + "}}";
	}

	private static String cast(double t, int graphic) {
		return "{'type':'player.position','elapsed_s':" + t + ",'payload':{'osrs':{'world_x':10,'world_y':10,'graphic':" + graphic + "}}}";
	}

	@Test
	public void iceAndStaffUseArrivalAndSeekingIsReversible() throws Exception {
		for (int[] pair : new int[][]{{368,369},{1040,1042},{1040,85}}) {
			var r = ReplayActorsTest.read(cast(0,pair[1]), spell(pair[0],1,1.87,"player"),
				cast(.6,pair[1]), cast(1.2,pair[1]), cast(1.8,pair[1]));
			var actor = r.sceneAt(0).actors.get("player");
			for (double t : new double[]{1.87,1.869,0,2,1.87}) {
				var effect = actor.sample(t).graphic;
				if (t < 1.87) assertNull(effect);
				else assertEquals(1.87, effect.start, 1e-9);
			}
		}
	}

	@Test
	public void consecutiveSplashesCanStartWithoutAnEmptyTick() throws Exception {
		var r = ReplayActorsTest.read(cast(0,85), spell(1040,1,2.1,"player"),spell(1040,3.4,4.5,"player"),
			cast(.6,85),cast(1.2,85),cast(1.8,85),cast(2.4,85),cast(3,85),cast(3.6,85),cast(4.2,85));
		var actor = r.sceneAt(0).actors.get("player");
		assertEquals(4.5,actor.sample(4.5).graphic.start,1e-9);
		assertNull(actor.sample(3).graphic);
		assertEquals(2.1,actor.sample(2.2).graphic.start,1e-9);
	}

	@Test
	public void unrelatedShotsNeverDelayMagic() throws Exception {
		for (String shot : new String[]{spell(1040,1,2,"player"),spell(368,1,2,"npc"),
			spell(368,1.1,2,"player"),spell(368,.8,2,"player")}) {
			var r = ReplayActorsTest.read(cast(0,369), shot);
			assertEquals(0, r.sceneAt(0).actors.get("player").sample(.1).graphic.start, 0);
		}
	}

	@Test
	public void sameTargetSimultaneousProjectilesUseMatchingSpell() throws Exception {
		var r = ReplayActorsTest.read(cast(0,369), spell(368,1,1.8,"player"), spell(1040,1,1.5,"player"),
			cast(.6,369), cast(1.2,369));
		var actor = r.sceneAt(0).actors.get("player");
		assertNull(actor.sample(1.79).graphic);
		assertEquals(1.8, actor.sample(1.8).graphic.start, 0);
	}

	@Test
	public void immediateLaunchUsesArrivalButClearedEffectsStayCleared() throws Exception {
		var r = ReplayActorsTest.read(cast(0,-1), spell(22,.1,1,"player"), cast(.6,74),
			cast(1.2,-1), cast(1.8,74));
		var actor = r.sceneAt(0).actors.get("player");
		assertNull(actor.sample(.9).graphic);
		assertEquals(1, actor.sample(1).graphic.start, 0);
		assertNull(actor.sample(1.3).graphic);
		assertEquals(1.8, actor.sample(1.8).graphic.start, 0);
	}

	private static FloatingScene viewer()
	{
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.SPOT, 199)).thenReturn(new byte[]{3, 0, 0, 1, (byte) 155, 0});
		ModelData data = mock(ModelData.class);
		Model model = FloatingSceneTest.triangle();
		when(client.loadModelData(411)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 850, -30, -50, -30)).thenReturn(model);
		return new FloatingScene(client);
	}

	@Test
	public void bothShotsInFlightLeaveAllTwelveFloorFiresVisibleAcrossSeeks() throws Exception
	{
		String[] rows = new String[15];
		rows[0] = ORIGIN;
		for (int i = 1; i <= 12; i++)
			rows[i] = SPARKS.replace("[1,199,10.5", "[" + i + ",199," + (i + .5));
		rows[13] = SHOT;
		rows[14] = SHOT.replace("0.25", "0.50");
		Recording recording = ReplayActorsTest.read(rows);
		FloatingScene scene = viewer();
		for (double time : new double[]{.10, .30, .60, 1.25, .60, .30})
		{
			FloatingFrame frame = null;
			for (int round = 0; round < 6; round++) frame = scene.capture(recording, time, ReplayCamera.HOME);
			assertEquals(12, frame.effects.stream().filter(e -> e.height == 296).map(e -> e.x).distinct().count());
			assertEquals(time == .60 ? 14 : time == .30 ? 13 : 12, frame.effects.size());
			assertEquals(1, frame.effects.stream().map(e -> e.mesh).distinct().count());
		}
	}

	@Test
	public void crowdedStationaryEffectsCannotHideAnIncomingShot() throws Exception
	{
		String[] rows = new String[66];
		rows[0] = ORIGIN;
		for (int i = 1; i <= 64; i++) rows[i] = SPARKS.replace("[1,199", "[" + i + ",199");
		rows[65] = SHOT;
		Recording recording = ReplayActorsTest.read(rows);
		assertEquals(64, recording.sceneAt(0).effects.slots.size());
		FloatingScene scene = viewer();
		for (double time : new double[]{.3, 1.25, .3})
		{
			FloatingFrame frame = scene.capture(recording, time, ReplayCamera.HOME);
			for (int i = 0; i < 12 && frame.effects.size() < (time < 1.25 ? 13 : 12); i++) frame = scene.capture(recording, time, ReplayCamera.HOME);
			assertEquals(time < 1.25, frame.effects.stream().anyMatch(effect -> effect.pitch > 0));
			assertEquals(time < 1.25 ? 13 : 12, frame.effects.size());
		}
	}

	@Test
	public void busyFlightsAndHazardsHaveSeparateBoundedWork() throws Exception
	{
		String[] rows = new String[65];
		rows[0] = ORIGIN;
		for (int i = 1; i <= 32; i++)
		{
			rows[i] = SPARKS.replace("[1,199", "[" + i + ",199");
			rows[i + 32] = SHOT;
		}
		Recording recording = ReplayActorsTest.read(rows);
		FloatingScene scene = viewer();
		FloatingFrame frame = null;
		for (int i = 0; i < 12; i++) frame = scene.capture(recording, .3, ReplayCamera.HOME);
		assertEquals(12, frame.effects.stream().filter(effect -> effect.pitch > 0).count());
		assertEquals(12, frame.effects.stream().filter(effect -> effect.height == 296).count());
		assertEquals(24, frame.effects.size());
	}

	@Test
	public void busyFlightPathsLeaveRoomForTheNextStationaryEffect() throws Exception
	{
		String[] rows = new String[66];
		java.util.Arrays.fill(rows, SHOT);
		rows[0] = ORIGIN;
		rows[65] = SPARKS.replace("'payload'", "'elapsed_s':1.5,'payload'");
		Recording recording = ReplayActorsTest.read(rows);
		assertEquals(64, recording.sceneAt(0).effects.slots.size());
		assertEquals(1, viewer().capture(recording, 1.5, ReplayCamera.HOME).effects.size());
	}

	@Test
	public void frameSubmitsLocalEffectsAndRemovesExpiredOnes() throws Exception
	{
		Recording recording = ReplayActorsTest.read(ORIGIN, SPARKS, SHOT,
			"{'type':'osrs.graphics','elapsed_s':0.4,'payload':{'end':[1]}}");
		FloatingScene scene = viewer();
		FloatingFrame frame = scene.capture(recording, .3, ReplayCamera.HOME);
		for (int i = 0; i < 3 && frame.effects.size() < 2; i++) frame = scene.capture(recording, .3, ReplayCamera.HOME);
		assertEquals(2, frame.effects.size());
		assertTrue(frame.effects.stream().anyMatch(effect -> effect.height == 296));
		assertTrue(frame.effects.stream().anyMatch(effect -> effect.pitch > 0));
		assertTrue(scene.capture(recording, 1.25, ReplayCamera.HOME).effects.isEmpty());
		assertEquals(1, scene.capture(recording, .75, ReplayCamera.HOME).effects.size());
	}
}
