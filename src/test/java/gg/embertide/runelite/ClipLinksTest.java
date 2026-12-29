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
	private static final String URL = ClipShare.SITE + "/replay/00000000-0000-4000-8000-000000000001#claim=" + "v".repeat(43);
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
		ClipLinks.Kept shared = new ClipLinks.Kept("shared.e4d", null, 15, URL, 12345, "b", null, true, true);
		shared.subfolder = "clips";
		shared.hidden = true;
		links.ready(shared);
		ClipLinks restored = new ClipLinks();
		restored.read(links.toJson(gson), gson);
		assertTrue(restored.state("local.e4d", 1).hasMicrophone);
		assertFalse(restored.state("local.e4d", 1).voiceIncluded);
		assertTrue(restored.state("shared.e4d", 1).hasMicrophone);
		assertTrue(restored.state("shared.e4d", 1).voiceIncluded);
		assertEquals("shared.e4d", restored.kept("shared.e4d").title);
		assertEquals("clips", restored.kept("shared.e4d").subfolder);
		assertTrue(restored.kept("shared.e4d").hidden);
	}

	@Test
	public void aMissingLinkNeedsAnExplicitReplacementAndTransientFailuresKeepTheOriginal()
	{
		ClipLinks.Kept old = new ClipLinks.Kept("clip", "Boss", 15, URL, 10, "example", "owner");
		links.ready(old);
		assertEquals(ClipLinks.Kind.EXPIRED, links.existingOrBegin("clip", 11, false).kind);
		assertEquals(old, links.verifying("clip"));
		assertNull(links.verifying("clip"));
		assertEquals(ClipLinks.Kind.VERIFYING, links.state("clip", 11).kind);
		links.cancel("clip");
		assertEquals(old, links.verifying("clip"));
		links.checked(old, null);
		assertEquals(ClipLinks.Kind.UNAVAILABLE, links.existingOrBegin("clip", 11, false).kind);
		assertNull(links.existingOrBegin("clip", 11, true));
		assertEquals(ClipLinks.Kind.CHECKING, links.state("clip", 11).kind);
	}

	@Test
	public void cancellingOrFailingAReplacementNeverReactivatesTheRevokedLink()
	{
		ClipLinks.Kept old = new ClipLinks.Kept("clip", "Boss", 15, URL, 1000, "example", "owner");
		links.ready(old);
		links.checked(links.verifying("clip"), null);
		assertNull(links.existingOrBegin("clip", 11, true));
		links.asking("clip", ClipLinks.Screen.ASK, true);
		links.cancel("clip");
		assertEquals(ClipLinks.Kind.UNAVAILABLE, links.state("clip", 11).kind);
		assertNull(links.existingOrBegin("clip", 11, true));
		links.failed("clip", "offline");
		assertEquals(ClipLinks.Kind.UNAVAILABLE, links.existingOrBegin("clip", 11, false).kind);
		assertNull(links.existingOrBegin("clip", 11, true));
		links.ready(new ClipLinks.Kept("clip", "Boss", 15, "https://embertide.gg/new", 2000, "new", null));
		assertEquals(ClipLinks.Kind.READY, links.state("clip", 11).kind);
	}

	@Test
	public void permanentShareKeepsItsUrlAfterRestartAndNeverShowsYear9999()
	{
		ClipLinks.Kept guest = new ClipLinks.Kept("clip", "Boss", 15, URL, 10, "example", "owner", true, true);
		guest.hidden = true;
		guest.subfolder = "clips";
		links.ready(guest);
		links.checked(links.verifying("clip"), guest.asShare("example", ClipShare.PERMANENT));
		links.read(links.toJson(gson), gson);
		assertTrue(links.kept("clip").hidden);
		assertTrue(links.kept("clip").voiceIncluded);
		assertTrue(links.kept("clip").hasMicrophone);
		assertEquals("clips", links.kept("clip").subfolder);
		assertNull(links.kept("clip").ownerKey);
		assertEquals(URL, links.kept("clip").url);
		assertEquals("Link stays on", EmbertidePanel.linkWords(links.state("clip", 11), 11));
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
		assertEquals(2, links.saved().size());
		assertEquals("a", links.saved().get(0).title);
		assertEquals("e", links.saved().get(1).title);
		assertNull(links.kept("e").recordingId);
		assertNull(links.kept("e").ownerKey);
		assertFalse(links.state("e", 1).hasMicrophone);
		assertFalse(links.state("e", 1).voiceIncluded);
		assertEquals(links.kept("e").url, links.kept("e").ownLink());
		links.read("{", gson);
		assertTrue(links.saved().isEmpty());
	}
}
