package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.Test;

public class ClipLinksTest
{
	private static final String URL = "https://embertide.gg/replay/example#claim=preview";
	private final Gson gson = new Gson();
	private final ClipLinks links = new ClipLinks();

	@Test
	public void freshGuestLinkShowsSevenDaysAndExpiresAtTheSavedDeadline()
	{
		long week = java.time.Duration.ofDays(7).toMillis();
		links.ready(new ClipLinks.Kept("clip.e4d", "Boss", 15, URL, week, "example", "owner"));
		links.read(links.toJson(gson), gson);
		assertEquals("7 days left", links.state("clip.e4d", 5000).left(5000));
		assertEquals("6 days left", links.state("clip.e4d", week / 7).left(week / 7));
		assertEquals("less than an hour left", links.state("clip.e4d", week - 1).left(week - 1));
		assertEquals(ClipLinks.Kind.EXPIRED, links.state("clip.e4d", week).kind);
	}

	@Test
	public void guestLinkKeepsOwnershipSeparateFromTheCopiedUrl()
	{
		links.ready(new ClipLinks.Kept("clip.gz", "Boss", 15.5, URL, 12345, "example", "owner"));
		String saved = links.toJson(gson);
		JsonObject row = gson.fromJson(saved, JsonObject.class).getAsJsonArray("links").get(0).getAsJsonObject();
		assertEquals("example", row.get("recording_id").getAsString());
		assertEquals("owner", row.get("owner_key").getAsString());
		assertEquals(12345, row.get("expires_at").getAsLong());

		links.read(saved, gson);
		ClipLinks.Kept kept = links.kept("clip.gz");
		assertEquals("Boss", kept.title);
		assertEquals(15.5, kept.seconds, 0);
		assertEquals(URL, links.state("clip.gz", 100).url);
		assertEquals(URL + "&key=owner", kept.ownLink());
		assertEquals(ClipLinks.Kind.EXPIRED, links.state("clip.gz", 12345).kind);
	}

	@Test
	public void localTrackAndLinkAudioSurviveRestartIndependently()
	{
		links.ready(new ClipLinks.Kept("local.e4d", "Local", 20, URL, 12345, "a", "key", true, false));
		links.ready(new ClipLinks.Kept("shared.e4d", null, 15, URL, 12345, "b", null, true, true));
		ClipLinks restored = new ClipLinks();
		restored.read(links.toJson(gson), gson);
		assertTrue(restored.state("local.e4d", 1).hasMicrophone);
		assertFalse(restored.state("local.e4d", 1).voiceIncluded);
		assertTrue(restored.state("shared.e4d", 1).hasMicrophone);
		assertTrue(restored.state("shared.e4d", 1).voiceIncluded);
		assertEquals("shared.e4d", restored.kept("shared.e4d").title);
	}

	@Test
	public void legacyLinksSurviveInvalidNeighborsAndMissingTitles()
	{
		links.read("{\"links\":[null,42,"
			+ "{\"name\":\"a\",\"seconds\":0,\"url\":\"https://embertide.gg/a\",\"expires_at\":20},"
			+ "{\"name\":\"b\",\"seconds\":\"bad\",\"url\":\"https://embertide.gg/b\",\"expires_at\":30},"
			+ "{\"name\":\"c\",\"seconds\":4,\"url\":\"http://embertide.gg/c\",\"expires_at\":40},"
			+ "{\"name\":\"d\",\"url\":\"https://embertide.gg/d\",\"expires_at\":50},"
			+ "{\"name\":\"e\",\"title\":null,\"seconds\":6,\"url\":\"https://embertide.gg/e\",\"expires_at\":60}]}", gson);
		assertEquals(2, links.live(0).size());
		assertEquals("a", links.live(0).get(0).title);
		assertEquals("e", links.live(0).get(1).title);
		assertNull(links.kept("e").recordingId);
		assertNull(links.kept("e").ownerKey);
		assertFalse(links.state("e", 1).hasMicrophone);
		assertFalse(links.state("e", 1).voiceIncluded);
		assertEquals(links.kept("e").url, links.kept("e").ownLink());
		links.read("{", gson);
		assertTrue(links.live(0).isEmpty());
	}
}
