package gg.embertide.runelite.viewer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.Color;
import java.awt.image.BufferedImage;
import net.runelite.client.game.SpriteManager;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.runelite.client.util.Filepath;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ReplayReviewTest
{
	private static final String TICK = "{'type':'player.position','payload':{'osrs':{'world_x':4,'world_y':8}},'elapsed_s':";
	private static final String START = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs','clip':{'at_s':3.8,'reason':'";
	private static final String HIT = "{'type':'osrs.hit','elapsed_s':3.17,'payload':{'amount':42,'health_ratio':0,'hitsplat_type':16,"
		+ "'target':'player','hitsplat_remaining':1.1}}\n";
	private static final String END = "{'type':'mccr.capture_end','elapsed_s':5}\n";

	static byte[] recording(String reason)
	{
		// The last hit lies just before the 3.2 s tick. The first death was in an earlier fight.
		String text = START + reason + "'}}\n" + TICK + "0}\n{'type':'player.death','elapsed_s':0.21}\n"
			+ TICK + "0.55}\n" + TICK + "1.28}\n" + TICK + "1.82}\n" + TICK + "2.42}\n" + TICK + "2.42}\n"
			+ "{'type':'osrs.motion','elapsed_s':2.7,'payload':{'samples':[['player',4.3,8.1,0,0,-1,-1,0]]}}\n"
			+ HIT + TICK + "3.2}\n"
			+ "{'type':'osrs.hit','elapsed_s':3.35,'payload':{'amount':2,'hitsplat_type':6,'target':'player'}}\n"
			+ "{'type':'player.death','elapsed_s':3.79}\n" + TICK + "3.81}\n" + END;
		return text.replace('\'', '"').getBytes(StandardCharsets.UTF_8);
	}

	private static Recording local(byte[] data) throws Exception
	{
		Filepath file = mock(Filepath.class);
		when(file.isFile()).thenReturn(true);
		when(file.openInputStream()).thenAnswer(x -> new ByteArrayInputStream(data));
		return new RecordingReader(TestJson.GSON).read(file);
	}

	@Test
	public void reviewBacksUpThreeRecordedTicksFromTheLastHitBeforeTheSelectedDeath() throws Exception
	{
		Recording r = local(recording("death"));
		assertTrue(r.review.deathClip);
		assertEquals(1.28, r.review.reviewStart, 0);
		assertEquals(2.42, r.review.step(2.90, r.duration, false), 0);
		assertEquals(1.82, r.review.step(2.42, r.duration, false), 0);
		assertEquals(3.2, r.review.step(2.42, r.duration, true), 0);
		assertEquals(0, r.review.step(0, r.duration, false), 0);
		assertEquals(5, r.review.step(3.81, r.duration, true), 0);
		assertEquals(5, r.review.step(5, r.duration, true), 0);
		assertEquals(3.81, r.review.step(5, r.duration, false), 0);
		assertFalse(local(recording("clip_key")).review.deathClip);
	}

	@Test
	public void partyAndThumbnailSourcesIgnoreEvenInjectedReviewRows() throws Exception
	{
		Recording r = new PartyClip(TestJson.GSON, recording("death")).recording;
		assertFalse(r.review.hasCombat());
		assertTrue(r.sceneAt(3.2).hits.isEmpty());
		assertTrue(Double.isNaN(r.review.reviewStart));
		assertEquals(1.82, r.review.step(1.28, 5, true), 0);
	}

	@Test
	public void localOverheadPrayersFollowChangesAndSeeksAndNeverReachParty() throws Exception
	{
		String text = START + "death'}}\n" + TICK + "0}\n"
			+ "{'type':'osrs.head_icons','elapsed_s':1,'payload':{'icons':[['player',2,-1],['boss',-1,-1,440,1]]}}\n"
			+ "{'type':'osrs.head_icons','elapsed_s':2,'payload':{'icons':[['player',0,-1],['boss',-1,-1]]}}\n"
			+ "{'type':'osrs.head_icons','elapsed_s':3,'payload':{'icons':[['player',-1,-1]]}}\n" + END;
		byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
		Recording recording = local(bytes);
		assertTrue(recording.review.hasCombat());
		assertTrue(recording.sceneAt(1).hits.isEmpty());
		Recording.Scene scene = recording.sceneAt(1);
		assertEquals(1, Recording.at(scene.prayers.get("boss"), 1.5).id);
		assertEquals(-1, Recording.at(scene.prayers.get("boss"), 2).id);
		ReplayActors.Figure f = new ReplayActors.Figure(new Recording.Actor("player"), null, null, -1, 0, 0);
		f.instance = new FloatingFrame.Instance(null, 0, 0, 0, 0);
		List<ReplayHit.Marker> labels = new ArrayList<>();
		for (double t : new double[]{.5, 1, 2, 3, 1.5}) ReplayHit.collect(labels, scene, f, t, null);
		assertEquals(3, labels.size());
		assertEquals(2, labels.get(0).prayer);
		assertEquals(0, labels.get(1).prayer);
		assertEquals(2, labels.get(2).prayer);
		f.actor.presence.add(new Recording.Presence(1.25, true));
		ReplayHit.collect(labels, scene, f, 1.5, null);
		assertEquals(3, labels.size());
		Recording party = new PartyClip(TestJson.GSON, bytes).recording;
		assertFalse(party.review.hasCombat());
		assertTrue(party.sceneAt(1).prayers.isEmpty());
	}

	@Test
	public void malformedOverheadsAndUnrecognisedSpriteArchivesAreIgnored()
	{
		Recording.Scene scene = new Recording.Scene(0, "osrs:surface");
		ReplayReview review = new ReplayReview();
		review.icons(scene, json("{'icons':[null,[],[null,2,-1],['a',15,-1],['b',-1,-1,9,2],['c','2',-1]]}")
			.getAsJsonArray("icons"), 1);
		assertTrue(scene.prayers.isEmpty());
		assertFalse(review.hasCombat());
	}

	@Test
	public void oldSparseClipsAndBadCuesHaveSafeFallbacks() throws Exception
	{
		String valid = START + "death'}}\n" + TICK + "0}\n" + END;
		Recording r = local(valid.getBytes(StandardCharsets.UTF_8));
		assertEquals(2, r.review.reviewStart, .00001);
		assertEquals(0, r.review.step(.3, 5, false), 0);
		assertEquals(5, r.review.step(4.9, 5, true), 0);
		assertTrue(Double.isNaN(local(valid.replace("3.8", "30").getBytes(StandardCharsets.UTF_8)).review.reviewStart));
		assertTrue(Double.isNaN(local(valid.replace("death", "drop").getBytes(StandardCharsets.UTF_8)).review.reviewStart));
		assertTrue(Double.isNaN(local(valid.replace("'death'", "{}").getBytes(StandardCharsets.UTF_8)).review.reviewStart));
	}

	@Test
	public void damageAndHealthFollowSeekingAndExpireOnTheRecordingClock() throws Exception
	{
		Recording r = local(recording("death"));
		assertEquals("", r.review.readout(r, 3.16));
		assertEquals("42 damage · 0 HP", r.review.readout(r, 3.17));
		assertEquals("Healed 2", r.review.readout(r, 3.36));
		assertEquals("", r.review.readout(r, 4.6));
		assertEquals("42 damage · 0 HP", r.review.readout(r, 3.2));
		r.scenes.add(new Recording.Scene(3.3, "osrs:surface"));
		assertEquals("", r.review.readout(r, 3.31));
	}

	@Test
	public void malformedAmountsAndTargetsAreIgnoredAndStacksRespectActorLifetimes()
	{
		Recording.Scene scene = new Recording.Scene(0, "osrs:surface");
		ReplayReview review = new ReplayReview();
		for (String invalid : new String[]{"-1", "1.2", "65536", "'9'", "true", "null", "{}"})
		{
			review.hit(scene, json("{'target':'player','amount':" + invalid + "}"), 1);
		}
		review.hit(scene, json("{'amount':9}"), 1);
		assertFalse(review.hasCombat());
		for (int i = 0; i < 10; i++) review.hit(scene, json("{'amount':0,'target':'npc'}"), 1);
		Recording.Actor npc = new Recording.Actor("npc");
		ReplayActors.Figure figure = new ReplayActors.Figure(npc, null, null, 0, 0, 0);
		figure.instance = new FloatingFrame.Instance(null, 0, 0, 0, 0);
		List<ReplayHit.Marker> out = new ArrayList<>();
		ReplayHit.collect(out, scene, figure, .99, null);
		assertTrue(out.isEmpty());
		ReplayHit.collect(out, scene, figure, 1, null);
		assertEquals(4, out.size());
		out.clear();
		ReplayHit.collect(out, scene, figure, 2.3, null);
		assertTrue(out.isEmpty());
		npc.presence.add(new Recording.Presence(1.1, true));
		ReplayHit.collect(out, scene, figure, 1.2, null);
		assertTrue(out.isEmpty());
	}

	private static byte[] combat(String rows) {
		return (START + "clip'}}\n" + rows + END).replace('\'', '"').getBytes(StandardCharsets.UTF_8);
	}

	private static String position(double t, int ratio, int scale, int animation) {
		return TICK.replace("'world_x'", "'logical_height':200,'animation':" + animation + ",'health_ratio':" + ratio
			+ ",'health_scale':" + scale + ",'world_x'") + t + "}\n";
	}

	private static List<ReplayHit.Marker> markers(Recording replay, String id, double time) {
		return markers(replay, id, time, null);
	}

	private static List<ReplayHit.Marker> markers(Recording replay, String id, double time, CacheModels models) {
		var scene = replay.sceneAt(time);
		var actor = scene.actors.get(id);
		var f = new ReplayActors.Figure(actor, actor.sample(time), null, -1, 0, 0);
		f.instance = new FloatingFrame.Instance(null, 0, 0, 0, 0);
		List<ReplayHit.Marker> out = new ArrayList<>();
		ReplayHit.collect(out, scene, f, time, models);
		return out;
	}

	@Test
	public void overlappingHitsKeepTheirSlotsWhenSeeking() throws Exception {
		var replay = local(combat(position(0, -1, -1, -1) + HIT.replace("3.17", "0.1") + HIT.replace("3.17", "0.4")));
		for (double time : new double[]{.2,.7,1.3,.7}) {
			var marks = markers(replay, "player", time);
			for (var mark : marks) assertEquals(mark.hit.time() == .1 ? 0 : 1, mark.slot);
			assertEquals(time == .7 ? 2 : 1, marks.size());
		}
	}

	@Test
	public void recordedFlagsSelectTheNativeArtAndTheRecordingClockControlsItsMotion() throws Exception {
		var client = mock(Client.class);
		var db = mock(IndexDataBase.class);
		var sprites = mock(SpriteManager.class);
		when(client.getIndexConfig()).thenReturn(db);
		var models = new CacheModels(client);
		// 10236 controls tint, 14196 controls max hits. Both switches have two choices.
		when(db.loadData(32, 16)).thenReturn(new byte[]{17,39,(byte)252,-1,-1,1,0,7,0,8,0});
		when(db.loadData(32, 8)).thenReturn(new byte[]{18,55,116,-1,-1,-1,-1,1,0,9,0,10,0});
		when(db.loadData(32, 10)).thenReturn(new byte[]{1,1,(byte)238,2,-1,-1,0,5,0,42,
			7,0,20,8,0,37,49,0,9,0,50,10,0,10,13,-1,-1,14,0,25,0});
		when(sprites.getSprite(42, 0)).thenReturn(image(24, 24, Color.MAGENTA));
		var replay = local(combat(position(3, -1, -1, -1)
			+ HIT.replace("'target'", "'hitsplat_tint_disabled':1,'hitsplat_maxhit_disabled':1,'target'")));
		assertTrue(markers(replay, "player", 3.26, models).isEmpty());
		var initial = markers(replay, "player", 3.27, models);
		assertEquals(1, initial.size());
		assertNotNull(initial.get(0).art);
		var frame = paint(initial, sprites);
		assertTrue(pixels(frame, Color.MAGENTA) > 350);
		assertTrue(pixels(frame, Color.YELLOW) > 0);
		assertEquals(0, pixels(paint(initial, null), Color.MAGENTA));
		var half = paint(markers(replay, "player", 3.77, models), sprites);
		int first = firstPixel(frame);
		assertEquals(first - 5*704 + 10, firstPixel(half));
		var faded = paint(markers(replay, "player", 4.02, models), sprites);
		assertEquals(128, new Color(faded.getRGB(firstPixel(faded)%704, firstPixel(faded)/704)).getRed(), 1);
		assertTrue(markers(replay, "player", 4.28, models).isEmpty());
		assertEquals(first, firstPixel(paint(markers(replay, "player", 3.27, models), sprites)));
		verify(db, times(1)).loadData(32, 10);
	}

	@Test
	public void legacyRowsChooseMineOrOtherAndTileTheMiddleOfTheSprite() throws Exception {
		var client = mock(Client.class);
		var db = mock(IndexDataBase.class);
		var sprites = mock(SpriteManager.class);
		when(client.getIndexConfig()).thenReturn(db);
		var models = new CacheModels(client);
		for (int i = 0; i < 4; i++) when(sprites.getSprite(100 + i, 0))
			.thenReturn(image(2, 12, new Color[]{Color.BLUE, Color.ORANGE, Color.GREEN, Color.RED}[i]));
		for (int id : new int[]{12,13,16,17}) {
			when(db.loadData(32, id)).thenReturn(new byte[]{3,0,100,4,0,101,5,0,102,6,0,103,0});
			var hit = "{'type':'osrs.hit','elapsed_s':0,'payload':{'target':'player','amount':" + (id < 16 ? 0 : 45)
				+ ",'source':'" + (id%2 == 0 ? "player" : "npc") + "'}}\n";
			var replay = local(combat(position(0,-1,-1,-1) + hit));
			var frame = paint(markers(replay, "player", .1, models), sprites);
			verify(db).loadData(32, id);
			int first = firstPixel(frame), x = first%704, y = first/704;
			assertEquals(Color.BLUE.getRGB(), frame.getRGB(x, y));
			assertEquals(Color.BLACK.getRGB(), frame.getRGB(x + 2, y));
			assertEquals(Color.ORANGE.getRGB(), frame.getRGB(x + 4, y));
			assertEquals(Color.GREEN.getRGB(), frame.getRGB(x + 8, y));
			assertEquals(Color.RED.getRGB(), frame.getRGB(704 - x - 1, y));
		}
	}

	private static int firstPixel(BufferedImage frame) {
		for (int i = 0; i < frame.getWidth()*frame.getHeight(); i++)
			if (frame.getRGB(i%frame.getWidth(), i/frame.getWidth()) != Color.BLACK.getRGB()) return i;
		throw new AssertionError("No hitsplat");
	}

	private static int pixels(BufferedImage frame, Color color) {
		int n = 0;
		for (int y = 0; y < frame.getHeight(); y++)
			for (int x = 0; x < frame.getWidth(); x++) if (frame.getRGB(x, y) == color.getRGB()) n++;
		return n;
	}

	@Test
	public void brokenAndCyclicHitDefinitionsUseFallbackAndDoNotBlockLaterTypes() {
		var client = mock(Client.class);
		var db = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(db);
		var models = new CacheModels(client);
		when(db.loadData(32, 7)).thenReturn(new byte[]{17,39,(byte)252,-1,-1,0,0,7,0});
		when(db.loadData(32, 8)).thenReturn(new byte[]{9});
		when(db.loadData(32, 9)).thenReturn(new byte[]{55});
		when(db.loadData(32, 10)).thenReturn(new byte[]{9,0,30,0});
		for (int id : new int[]{-1,7,8,9,65535}) assertNull(models.mark(id, 0));
		assertEquals(.6, models.mark(10, 0).duration, .001);
	}

	@Test
	public void replacementPolicyOnlyAcceptsLargerHitsAndSeeksRestoreThePriorFour() throws Exception {
		var client = mock(Client.class);
		var db = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(db);
		when(db.loadData(32, 16)).thenReturn(new byte[]{12,1,0});
		var models = new CacheModels(client);
		StringBuilder rows = new StringBuilder(position(0, -1, -1, -1));
		int i = 0;
		for (int amount : new int[]{4,2,6,7,1,8})
			rows.append(HIT.replace("3.17", "0." + ++i).replace("42", Integer.toString(amount)));
		var replay = local(combat(rows.toString()));
		for (double time : new double[]{.51,.61,.45}) {
			var marks = markers(replay, "player", time, models);
			assertEquals(4, marks.size());
			assertEquals(1, marks.get(1).slot);
			assertEquals((time > .6 ? "8" : "2") + " damage · 0 HP", marks.get(1).hit.readout());
		}
	}

	private static BufferedImage image(int width, int height, Color colour) {
		var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		var g = image.createGraphics();
		g.setColor(colour);
		g.fillRect(0, 0, width, height);
		g.dispose();
		return image;
	}

	private static BufferedImage paint(List<ReplayHit.Marker> marks, SpriteManager sprites) {
		var frame = image(704, 396, Color.BLACK);
		var raster = new ReplayRaster();
		raster.reset(frame, 0, 0, 200, 0, 0, 840, 0);
		var g = frame.createGraphics();
		for (var marker : marks) {
			marker.project(raster);
			marker.paint(g, 704, 396, sprites);
		}
		g.dispose();
		return frame;
	}

	@Test
	public void spritesUseTheRecordedPrayerAndPartialBarAboveThePlayer() throws Exception {
		byte[] rows = combat(position(0, 15, 30, -1)
			+ "{'type':'osrs.head_icons','elapsed_s':0,'payload':{'icons':[['player',2,-1]]}}\n"
			+ position(1, -1, -1, -1));
		var replay = local(rows);
		var sprites = mock(SpriteManager.class);
		when(sprites.getSprite(440, 2)).thenReturn(image(24, 24, Color.YELLOW));
		when(sprites.getSprite(2176, 0)).thenReturn(image(30, 5, Color.CYAN));
		when(sprites.getSprite(2177, 0)).thenReturn(image(30, 5, Color.PINK));
		var marks = markers(replay, "player", 0);
		var frame = paint(marks, sprites);
		assertEquals(Color.CYAN.getRGB(), frame.getRGB(351, 191));
		assertEquals(Color.PINK.getRGB(), frame.getRGB(352, 191));
		assertEquals(Color.YELLOW.getRGB(), frame.getRGB(352, 187));
		assertEquals(Color.BLACK.getRGB(), frame.getRGB(352, 189));
		assertNull(markers(replay, "player", 1).get(0).bar);
		assertNotNull(markers(replay, "player", .2).get(0).bar);
		assertEquals(Color.YELLOW.getRGB(), paint(marks, sprites).getRGB(352, 187));
		var party = new PartyClip(TestJson.GSON, rows).recording;
		assertFalse(party.review.hasBars);
		assertTrue(markers(party, "player", 0).isEmpty());
	}

	@Test
	public void barsClampBoostsRespectZeroAndDistinguishTheJumpCharge() throws Exception {
		var replay = local(combat(position(0, 0, 30, -1) + position(1, 40, 30, -1)
			+ position(2, 13, 50, 15256) + position(3, 1, 50, -1)));
		assertTrue(replay.review.hasBars);
		assertTrue(replay.sceneAt(0).hits.isEmpty());
		assertEquals(Color.RED.getRGB(), paint(markers(replay, "player", 0), null).getRGB(337, 191));
		assertEquals(Color.GREEN.getRGB(), paint(markers(replay, "player", 1), null).getRGB(366, 191));
		var charge = markers(replay, "player", 2);
		var sprites = mock(SpriteManager.class);
		var frame = paint(charge, sprites);
		verify(sprites).getSprite(2473, 0);
		verify(sprites).getSprite(2474, 0);
		assertEquals(Color.YELLOW.getRGB(), frame.getRGB(339, 191));
		assertEquals(Color.DARK_GRAY.getRGB(), frame.getRGB(340, 191));
		assertEquals(Color.GREEN.getRGB(), paint(markers(replay, "player", 3), null).getRGB(327, 191));
		assertTrue(markers(replay, "player", 4.51).isEmpty());
	}

	@Test
	public void npcPoseHonoursRecordedHeightAndDoesNotReuseAFormerOccupantsBar() throws Exception {
		String pose = "{'type':'osrs.poses','elapsed_s':0,'payload':{'poses':[['boss',4,8,0,1,0,-1,-1,0,-1,3,0,7,200,20,40]]}}\n";
		var replay = local(combat(position(0, -1, -1, -1) + pose
			+ "{'type':'osrs.head_icons','elapsed_s':0,'payload':{'icons':[['boss',-1,-1,440,1]]}}\n"));
		var marks = markers(replay, "boss", .5);
		assertEquals(1, marks.size());
		assertEquals(1, marks.get(0).prayer);
		assertEquals(200, marks.get(0).head);
		var sprites = mock(SpriteManager.class);
		when(sprites.getSprite(440, 1)).thenThrow(new IllegalStateException());
		var frame = paint(marks, sprites);
		verify(sprites).getSprite(2431, 0);
		assertEquals(Color.GREEN.getRGB(), frame.getRGB(332, 191));
		assertEquals(Color.RED.getRGB(), frame.getRGB(352, 191));
		replay.sceneAt(0).actors.get("boss").presence.add(new Recording.Presence(.7, true));
		assertTrue(markers(replay, "boss", .8).isEmpty());
		assertFalse(markers(replay, "boss", .5).isEmpty());
	}

	@Test
	public void newerHitUsesPlayerHpAndANewerPoseCanClearIt() throws Exception {
		String hit = "{'type':'osrs.hit','elapsed_s':0.5,'payload':{'amount':2,'target':'player','health_ratio':49,'health_scale':98}}\n";
		var replay = local(combat(position(0, -1, -1, -1) + hit + position(1, -1, -1, -1)));
		var marks = markers(replay, "player", .6);
		assertEquals(2, marks.size());
		var frame = paint(marks, null);
		assertEquals(Color.GREEN.getRGB(), frame.getRGB(351, 191));
		assertEquals(Color.RED.getRGB(), frame.getRGB(352, 191));
		assertEquals(1, markers(replay, "player", 1).size());
		assertTrue(markers(replay, "player", 2).isEmpty());
	}

	@Test
	public void sparseHitsExpireAndBadValuesNeverChooseSpriteIds() throws Exception {
		String hit = "{'type':'osrs.hit','elapsed_s':0,'payload':{'amount':1,'target':'player','health_ratio':1,'health_scale':99}}\n";
		var replay = local(combat(TICK + "0}\n" + hit + TICK + "4}\n"));
		assertNotNull(markers(replay, "player", 4).get(0).bar);
		assertTrue(markers(replay, "player", 6.1).isEmpty());
		for (String invalid : new String[]{"'2'", "1.25", "-1", "65536", "null", "{}"}) {
			var row = position(0, 1, 30, -1).replace("ratio':1", "ratio':" + invalid);
			assertTrue(markers(local(combat(row)), "player", 0).isEmpty());
		}
	}

	@Test
	public void everySupportedWidthChoosesItsOwnSpritePairAndUnknownScalesUseThirty() {
		var sprites = mock(SpriteManager.class);
		var frame = image(320, 40, Color.BLACK);
		var g = frame.createGraphics();
		int[] scales = {30, 40, 50, 60, 70, 80, 90, 100, 120, 140, 160, 65535};
		int[] fronts = {2176, 2431, 2178, 2180, 2971, 2182, 5609, 2184, 2186, 2188, 2190, 2176};
		for (int i = 0; i < scales.length; i++) {
			ReplayHit.Bar.of(1, scales[i], scales[i]).paint(g, sprites, 160, 20);
			verify(sprites).getSprite(fronts[i], 0);
			verify(sprites).getSprite(fronts[i] + 1, 0);
			clearInvocations(sprites);
		}
		g.dispose();
	}

	private static JsonObject json(String text)
	{
		return new JsonParser().parse(text).getAsJsonObject();
	}
}
