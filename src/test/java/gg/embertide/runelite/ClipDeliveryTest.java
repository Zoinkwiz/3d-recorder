package gg.embertide.runelite;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.google.gson.Gson;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.junit.Before;
import org.junit.Test;

public class ClipDeliveryTest
{
	private static final String ID = "00000000-0000-0000-0000-000000000001";
	private static final String TOKEN = "x".repeat(43);
	private static final String WATCH = ClipShare.SITE + "/r/s" + TOKEN;
	private static final String GUEST = ClipShare.SITE + "/replay/" + ID + "?poster=a." + "q".repeat(16) + "." + "v".repeat(90);
	private final EmbertidePlugin plugin = new EmbertidePlugin();
	private final ClipLinks links = new ClipLinks();
	private final List<String> copied = new ArrayList<>();
	private final List<Request> posted = new ArrayList<>();
	private final Queue<Runnable> scheduled = new ArrayDeque<>();
	private final ClipWebhooks hooks = new ClipWebhooks(request -> {
		posted.add(request);
		return mock(Call.class);
	});
	private long now;

	private void set(String name, Object value) throws Exception
	{
		Field field = EmbertidePlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(plugin, value);
	}

	@Before
	public void setup() throws Exception
	{
		var worker = mock(ScheduledExecutorService.class);
		when(worker.schedule(any(Runnable.class), eq(2L), eq(TimeUnit.SECONDS))).thenAnswer(call -> {
			scheduled.add(call.getArgument(0));
			return null;
		});
		set("enabled", true);
		set("config", mock(EmbertideConfig.class));
		set("links", links);
		set("network", worker);
		set("webhooks", hooks);
		assertTrue(hooks.add("https://hooks.example.org/clip", Set.of("kill")));
		plugin.clipboard = copied::add;
		plugin.nanos = () -> now;
	}

	private void start(String name, String url, ClipShare share) throws Exception
	{
		var saved = new EmbertidePlugin.SavedFile(name, 10, "Boss");
		saved.delivery = hooks.plan(name.equals("dink") ? "dink" : "kill");
		set("savedClips", List.of(saved));
		var kept = new ClipLinks.Kept(name, "Boss", 10, url, ClipShare.PERMANENT, ID, "never-send-this");
		set("latestUpload", name);
		links.preparing(kept);
		plugin.deliver(kept, new ClipShare.Link(url, kept.expiresAt, ID, kept.ownerKey), share, 60_000_000_000L);
	}

	private ClipShare states(String... replies)
	{
		var queue = new ArrayDeque<>(List.of(replies));
		return new ClipShare((method, url, headers, body) -> {
			assertEquals("HEAD", method);
			assertTrue(headers.isEmpty());
			assertNull(body);
			assertEquals(ClipShare.SITE + "/embed/r/s" + TOKEN, url);
			String answer = queue.remove();
			if ("error".equals(answer)) throw new IOException("offline");
			return new ClipShare.Answer(200, answer);
		}, new Gson());
	}

	@Test
	public void theFirstCopyAndWebhookWaitForAPlayableMovie() throws Exception
	{
		start("file", WATCH, states("pending", "error", "pending", "ready"));
		for (int i = 0; i < 3; i++)
		{
			assertTrue(copied.isEmpty());
			assertTrue(posted.isEmpty());
			var state = plugin.linkState("file");
			assertEquals(ClipLinks.Kind.PREPARING, state.kind);
			assertTrue(state.pending());
			assertEquals("Preparing video…", EmbertidePanel.linkWords(state, 0));
			assertNull(links.verifying("file"));
			assertEquals(WATCH, links.kept("file").url);
			scheduled.remove().run();
		}
		assertEquals(List.of(WATCH), copied);
		assertEquals(1, posted.size());
		assertEquals(ClipLinks.Kind.READY, plugin.linkState("file").kind);
		assertTrue(scheduled.isEmpty());
	}

	@Test
	public void dinkVideoWaitsForCompactGuestAndRoutesOnceAcrossOverlaps() throws Exception
	{
		assertTrue(hooks.add("https://hooks.example.org/dink", Set.of("dink", "death")));
		assertEquals(1, hooks.destinations(hooks.plan("death", true)));
		assertEquals(2, hooks.destinations(hooks.plan("kill", true)));
		assertEquals(1, hooks.destinations(hooks.plan("dink")));
		var url = ReplayLink.guest(ID, TOKEN, true);
		start("dink", url, new ClipShare((method, endpoint, headers, body) -> {
			assertEquals("HEAD", method);
			assertEquals(url.replace("/r/", "/embed/r/"), endpoint);
			return new ClipShare.Answer(200, "ready");
		}, new Gson()));
		assertEquals(List.of(url), copied);
		assertEquals(1, posted.size());
	}

	@Test
	public void theProbeOmitsTheClaimAndOwnerButTheCopiedLinkStillWorks() throws Exception
	{
		String url = GUEST + "#claim=" + TOKEN;
		start("guest", url, new ClipShare((method, endpoint, headers, body) -> {
			assertEquals("HEAD", method);
			assertEquals(GUEST.replace("/replay/", "/embed/replay/"), endpoint);
			assertTrue(headers.isEmpty());
			assertNull(body);
			return new ClipShare.Answer(200, "ready");
		}, new Gson()));
		assertEquals(List.of(url), copied);
		assertEquals(1, posted.size());
	}

	@Test
	public void timeoutAndTerminalFailureKeepTheLinkWithoutSendingAStill() throws Exception
	{
		start("timeout", WATCH, states("pending", "pending"));
		now = 60_000_000_000L;
		scheduled.remove().run();
		start("failed", WATCH, states("still"));
		assertTrue(copied.isEmpty());
		assertTrue(posted.isEmpty());
		assertTrue(scheduled.isEmpty());
		for (String name : List.of("timeout", "failed")) assertEquals(WATCH, plugin.linkState(name).url);
	}

	@Test
	public void disabledPreviewsDoNotDelaySharing() throws Exception
	{
		start("optout", WATCH, null);
		start("disabled", WATCH, new ClipShare((method, url, headers, body) -> new ClipShare.Answer(404, "off"), new Gson()));
		assertEquals(List.of(WATCH, WATCH), copied);
		assertEquals(2, posted.size());
		assertTrue(scheduled.isEmpty());
	}

	@Test
	public void oldSiteWithoutEitherEndpointStillPostsANewReplay() throws Exception
	{
		var paths = new ArrayList<String>();
		assertTrue(hooks.add("https://hooks.example.org/dink", Set.of("dink")));
		start("dink", WATCH, new ClipShare((method, url, headers, body) -> {
			assertEquals("HEAD", method);
			paths.add(url.substring(ClipShare.SITE.length()));
			return new ClipShare.Answer(404, null);
		}, new Gson()));
		assertEquals(List.of("/embed/r/s" + TOKEN, "/embed/status"), paths);
		assertEquals(List.of(WATCH), copied);
		assertEquals(1, posted.size());
	}

	@Test
	public void missingGuestTicketAndUnknown404DoNotReleaseTheLink() throws Exception
	{
		start("noTicket", ClipShare.SITE + "/replay/" + ID + "#claim=" + TOKEN, states());
		start("missing", WATCH, new ClipShare((method, url, headers, body) ->
			url.endsWith("/embed/status") ? new ClipShare.Answer(200, "on") : new ClipShare.Answer(404, null), new Gson()));
		assertTrue(copied.isEmpty());
		assertTrue(posted.isEmpty());
		assertTrue(scheduled.isEmpty());
	}

	@Test
	public void httpReadsTheHeadHeaderAndPreservesUploadContentType() throws Exception
	{
		set("okHttpClient", new OkHttpClient.Builder().addInterceptor(chain -> {
			Request request = chain.request();
			if (request.method().equals("HEAD"))
			{
				assertNull(request.body());
				assertNull(request.header("Authorization"));
				assertNull(request.header("Cookie"));
			}
			else
			{
				assertEquals("POST", request.method());
				assertEquals("application/json", request.header("Content-Type"));
				assertEquals(2, request.body().contentLength());
			}
			return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
				.code(200).message("OK").header("X-Clip-Preview", "ready")
				.body(ResponseBody.create(null, "{}")).build();
		}).build());
		var send = EmbertidePlugin.class.getDeclaredMethod("send", String.class, String.class, Map.class, byte[].class);
		send.setAccessible(true);
		var probe = (ClipShare.Answer) send.invoke(plugin, "HEAD", ClipShare.SITE + "/embed/r/s" + TOKEN, Map.of(), null);
		assertEquals("ready", probe.body);
		var post = (ClipShare.Answer) send.invoke(plugin, "POST", ClipShare.SITE + "/api/recordings/" + ID + "/poster",
			Map.of("content-type", "application/json"), new byte[2]);
		assertEquals("{}", post.body);
	}

	@Test
	public void aLateResultCannotReplaceANewerCopy() throws Exception
	{
		start("old", WATCH, states("pending", "ready"));
		start("new", GUEST + "#claim=" + TOKEN, null);
		scheduled.remove().run();
		assertEquals(List.of(GUEST + "#claim=" + TOKEN), copied);
	}

	@Test
	public void deletedOrCancelledJobsNeverDeliver() throws Exception
	{
		start("deleted", WATCH, states("pending"));
		links.forget("deleted");
		scheduled.remove().run();
		start("cancelled", WATCH, states("pending", "ready"));
		links.endPreviews();
		scheduled.remove().run();
		assertTrue(posted.isEmpty());
		assertTrue(copied.isEmpty());
	}
}
