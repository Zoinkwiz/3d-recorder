package gg.embertide.runelite.viewer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
		return new RecordingReader().read(file);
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
		Recording r = new PartyClip(recording("death")).recording;
		assertFalse(r.review.hasHits());
		assertTrue(r.sceneAt(3.2).hits.isEmpty());
		assertTrue(Double.isNaN(r.review.reviewStart));
		assertEquals(1.82, r.review.step(1.28, 5, true), 0);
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
		assertFalse(review.hasHits());
		for (int i = 0; i < 10; i++) review.hit(scene, json("{'amount':0,'target':'npc'}"), 1);
		Recording.Actor npc = new Recording.Actor("npc");
		ReplayActors.Figure figure = new ReplayActors.Figure(npc, null, null, 0, 0, 0);
		figure.instance = new FloatingFrame.Instance(null, 0, 0, 0, 0);
		List<ReplayHit.Marker> out = new ArrayList<>();
		ReplayHit.collect(out, scene.hits.get("npc"), figure, .99);
		assertTrue(out.isEmpty());
		ReplayHit.collect(out, scene.hits.get("npc"), figure, 1);
		assertEquals(4, out.size());
		out.clear();
		ReplayHit.collect(out, scene.hits.get("npc"), figure, 2.3);
		assertTrue(out.isEmpty());
		npc.presence.add(new Recording.Presence(1.1, true));
		ReplayHit.collect(out, scene.hits.get("npc"), figure, 1.2);
		assertTrue(out.isEmpty());
	}

	private static JsonObject json(String text)
	{
		return new JsonParser().parse(text).getAsJsonObject();
	}
}
