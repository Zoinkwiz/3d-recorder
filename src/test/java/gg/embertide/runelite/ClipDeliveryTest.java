package gg.embertide.runelite;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.google.gson.Gson;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginMessage;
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
	private final Queue<Runnable> scheduled = new ArrayDeque<>();
	private final Queue<BooleanSupplier> callbacks = new ArrayDeque<>();
	private final List<PluginMessage> messages = new ArrayList<>();
	private final EmbertideConfig config = mock(EmbertideConfig.class);
	private final Client client = mock(Client.class);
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
		when(worker.schedule(any(Runnable.class), anyLong(), eq(TimeUnit.SECONDS))).thenAnswer(call -> {
			long seconds = call.getArgument(1);
			assertTrue(seconds == 2 || seconds == 5);
			scheduled.add(call.getArgument(0));
			return null;
		});
		set("enabled", true);
		set("config", config);
		set("links", links);
		set("network", worker);
		plugin.clipboard = copied::add;
		plugin.nanos = () -> now;
	}

	private void dinkClips(String... names) throws Exception
	{
		when(config.clipDink()).thenReturn(true);
		when(config.clipThumbnail()).thenReturn(true);
		when(config.clipDinkLinks()).thenReturn(true);
		when(config.accountSalt()).thenReturn("test");
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getAccountHash()).thenReturn(42L);
		set("client", client);
		var bus = mock(EventBus.class);
		doAnswer(call -> { messages.add(call.getArgument(0)); return null; }).when(bus).post(any(PluginMessage.class));
		set("eventBus", bus);
		var thread = mock(ClientThread.class);
		doAnswer(call -> { callbacks.add(call.getArgument(0)); return null; }).when(thread).invokeLater(any(BooleanSupplier.class));
		set("clientThread", thread);
		var files = new ArrayList<EmbertidePlugin.SavedFile>();
		for (String name : names)
		{
			var file = new EmbertidePlugin.SavedFile(name, 10, "Private clip title");
			file.dinkPost = new ClipTriggers.DinkPost(0, AccountKey.of("test", 42L));
			files.add(file);
		}
		set("savedClips", files);
	}

	private void start(String name, String url, ClipShare share) throws Exception
	{
		var kept = new ClipLinks.Kept(name, "Boss", 10, url, ClipShare.PERMANENT, ID, "never-send-this");
		set("latestUpload", name);
		links.preparing(kept);
		plugin.deliver(kept, new ClipShare.Link(url, kept.expiresAt, ID, kept.ownerKey), share, 60_000_000_000L);
	}

	@Test
	public void tvUsesOnlyTheViewerAndDoesNotChangeStudioOrClipboard() throws Exception
	{
		String guest = ReplayLink.guest(ID,TOKEN,true);
		for(String original : List.of(WATCH,guest)){
			String expected = ClipShare.TV+original.substring((ClipShare.SITE+"/r/").length());
			var share = new ClipShare((method,url,headers,body) -> {
				assertEquals("POST",method);
				assertEquals(ClipShare.TV+"submit",url);
				assertEquals(Set.of("content-type"),headers.keySet());
				assertEquals("{\"clip\":\""+expected.substring(ClipShare.TV.length())+"\"}",new String(body,java.nio.charset.StandardCharsets.UTF_8));
				return new ClipShare.Answer(202,"pending");
			},new Gson());
			assertEquals(expected,share.submitDink(original));
			assertNull(share.submitDink(original+"#key=secret"));
			assertNull(share.submitDink(ReplayLink.guest(ID,TOKEN,false)));
		}
		dinkClips("tv");
		var kept = new ClipLinks.Kept("tv","Boss",10,WATCH,ClipShare.PERMANENT,ID,"never-send-this");
		links.preparing(kept);
		set("latestUpload","tv");
		String tv=ClipShare.TV+"s"+TOKEN;
		var share=new ClipShare((method,url,headers,body)->{
			assertEquals("HEAD",method);
			assertEquals(tv,url);
			return new ClipShare.Answer(200,"ready");
		},new Gson());
		plugin.deliver(kept,new ClipShare.Link(WATCH,kept.expiresAt,ID,kept.ownerKey),share,1,tv);
		assertTrue(callbacks.remove().getAsBoolean());
		assertEquals(tv,messages.get(0).getData().get("text"));
		assertEquals(List.of(WATCH),copied);
		assertEquals(WATCH,links.kept("tv").url);
	}

	@Test
	public void tvWaitsBeyondClipboardTimeoutAndChecksConsentAtDelivery() throws Exception
	{
		dinkClips("late", "withdrawn");
		String tv=ClipShare.TV+"s"+TOKEN;
		for(String name : List.of("late", "withdrawn")){
			var kept = new ClipLinks.Kept(name,"Event",10,WATCH,ClipShare.PERMANENT,ID,null);
			links.preparing(kept);
			var states=new java.util.ArrayDeque<>(List.of("pending","ready"));
			var share=new ClipShare((method,url,headers,body)->{
				assertEquals(tv,url);
				String state=states.remove();
				return new ClipShare.Answer("pending".equals(state) ? 202 : 200,state);
			},new Gson());
			plugin.deliver(kept,new ClipShare.Link(WATCH,kept.expiresAt,ID,null),share,now,tv);
			assertTrue(callbacks.isEmpty());
			scheduled.remove().run();
			if("withdrawn".equals(name)) when(config.clipThumbnail()).thenReturn(false);
			assertTrue(callbacks.remove().getAsBoolean());
		}
		assertTrue(copied.isEmpty());
		assertEquals(1,messages.size());
		assertEquals(tv,messages.get(0).getData().get("text"));
	}

	@Test
	public void tvFailureFallsBackAndNeverTrustsTheReturnedLocation() throws Exception
	{
		var share=new ClipShare((method,url,headers,body)->new ClipShare.Answer(404,"unavailable"),new Gson());
		assertNull(share.submitDink(WATCH));
		assertNull(new ClipShare((method,url,headers,body)->new ClipShare.Answer(200,"https://example.invalid/"),new Gson()).submitDink(WATCH));
		dinkClips("tv");
		var kept = new ClipLinks.Kept("tv","Boss",10,WATCH,ClipShare.PERMANENT,ID,null);
		links.preparing(kept);
		plugin.deliver(kept,new ClipShare.Link(WATCH,kept.expiresAt,ID,null),share,1,ClipShare.TV+"s"+TOKEN);
		assertTrue(callbacks.remove().getAsBoolean());
		assertEquals(WATCH,messages.get(0).getData().get("text"));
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
	public void dinkWaitsForVideoEvenIfAnotherClipTakesTheClipboard() throws Exception
	{
		dinkClips("first");
		start("first", WATCH, states("pending", "ready"));
		start("second", ReplayLink.guest(ID, TOKEN, false), null);
		assertTrue(callbacks.isEmpty());
		scheduled.remove().run();
		assertTrue(callbacks.remove().getAsBoolean());
		assertEquals(List.of(ReplayLink.guest(ID, TOKEN, false)), copied);
		assertEquals(1, messages.size());
		assertEquals(WATCH, messages.get(0).getData().get("text"));
	}

	@Test
	public void dinkCanStillPostTheWatchLinkAfterAPreviewTimeout() throws Exception
	{
		dinkClips("timeout", "still");
		start("timeout", WATCH, states("pending", "pending", "pending"));
		now = TimeUnit.MINUTES.toNanos(1);
		scheduled.remove().run();
		assertTrue(callbacks.isEmpty());
		now = TimeUnit.MINUTES.toNanos(4);
		scheduled.remove().run();
		assertTrue(scheduled.isEmpty());
		start("still", WATCH, states("still"));
		callbacks.forEach(callback -> assertTrue(callback.getAsBoolean()));
		assertEquals(2, messages.size());
		for (var message : messages) assertEquals(WATCH, message.getData().get("text"));
		assertTrue(copied.isEmpty());
	}

	@Test
	public void slowRenderWaitsForDinkOnlyAndNeverCopiesLate() throws Exception
	{
		dinkClips("slow");
		start("slow", WATCH, states("pending", "pending", "error", "ready"));
		now = TimeUnit.MINUTES.toNanos(1);
		scheduled.remove().run();
		assertEquals(ClipLinks.Kind.READY, plugin.linkState("slow").kind);
		assertTrue(callbacks.isEmpty());
		now += TimeUnit.SECONDS.toNanos(5);
		scheduled.remove().run();
		assertTrue(callbacks.isEmpty());
		now += TimeUnit.SECONDS.toNanos(5);
		scheduled.remove().run();
		assertTrue(callbacks.remove().getAsBoolean());
		assertEquals(1, messages.size());
		assertEquals(WATCH, messages.get(0).getData().get("text"));
		assertTrue(copied.isEmpty());
		assertTrue(scheduled.isEmpty());
	}

	@Test
	public void slowRenderStopsCheckingWhenLinkOrConsentIsWithdrawn() throws Exception
	{
		dinkClips("deleted", "disabled");
		now = TimeUnit.MINUTES.toNanos(1);
		start("deleted", WATCH, states("pending"));
		links.forget("deleted");
		scheduled.remove().run();
		start("disabled", WATCH, states("pending"));
		var change = new ConfigChanged();
		change.setGroup(EmbertideConfig.GROUP);
		change.setKey("clipDinkLinks");
		change.setNewValue("false");
		plugin.onConfigChanged(change);
		scheduled.remove().run();
		assertTrue(callbacks.isEmpty());
		assertTrue(scheduled.isEmpty());
	}

	@Test
	public void dinkWaitsForTheSamePlayerToFinishLoadingAndDropsStalePosts() throws Exception
	{
		dinkClips("death", "stale");
		start("death", WATCH, null);
		var death = callbacks.remove();
		when(client.getGameState()).thenReturn(GameState.LOADING, GameState.LOGGED_IN);
		assertFalse(death.getAsBoolean());
		assertTrue(messages.isEmpty());
		assertTrue(death.getAsBoolean());
		assertEquals(1, messages.size());
		start("stale", WATCH, null);
		var stale = callbacks.remove();
		when(client.getGameState()).thenReturn(GameState.HOPPING);
		assertFalse(stale.getAsBoolean());
		now = TimeUnit.SECONDS.toNanos(30);
		assertTrue(stale.getAsBoolean());
		assertEquals(1, messages.size());
	}

	@Test
	public void queuedDinkPostsCheckConsentAccountAndLinkAgain() throws Exception
	{
		dinkClips("deleted", "changed", "revoked", "disabled", "owner");
		start("deleted", WATCH, null);
		links.forget("deleted");
		assertTrue(callbacks.remove().getAsBoolean());
		start("changed", WATCH, null);
		when(client.getAccountHash()).thenReturn(43L);
		assertTrue(callbacks.remove().getAsBoolean());
		when(client.getAccountHash()).thenReturn(42L);
		start("disabled", WATCH, null);
		when(config.clipDinkLinks()).thenReturn(false);
		assertTrue(callbacks.remove().getAsBoolean());
		when(config.clipDinkLinks()).thenReturn(true);
		start("owner", WATCH + "&key=private", null);
		assertTrue(callbacks.isEmpty());
		start("revoked", WATCH, null);
		var event = new ConfigChanged();
		event.setGroup(EmbertideConfig.GROUP);
		event.setKey("clipDinkLinks");
		event.setNewValue("false");
		plugin.onConfigChanged(event);
		assertTrue(callbacks.remove().getAsBoolean());
		assertTrue(messages.isEmpty());
	}

	@Test
	public void theFirstCopyWaitsForAPlayableMovie() throws Exception
	{
		start("file", WATCH, states("pending", "error", "pending", "ready"));
		for (int i = 0; i < 3; i++)
		{
			assertTrue(copied.isEmpty());
			var state = plugin.linkState("file");
			assertEquals(ClipLinks.Kind.PREPARING, state.kind);
			assertTrue(state.pending());
			assertEquals("Preparing video…", EmbertidePanel.linkWords(state, 0));
			assertNull(links.verifying("file"));
			assertEquals(WATCH, links.kept("file").url);
			scheduled.remove().run();
		}
		assertEquals(List.of(WATCH), copied);
		assertEquals(ClipLinks.Kind.READY, plugin.linkState("file").kind);
		assertTrue(scheduled.isEmpty());
	}

	@Test
	public void dinkVideoWaitsForCompactGuestPreview() throws Exception
	{
		var url = ReplayLink.guest(ID, TOKEN, true);
		start("dink", url, new ClipShare((method, endpoint, headers, body) -> {
			assertEquals("HEAD", method);
			assertEquals(url.replace("/r/", "/embed/r/"), endpoint);
			return new ClipShare.Answer(200, "ready");
		}, new Gson()));
		assertEquals(List.of(url), copied);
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
	}

	@Test
	public void timeoutAndTerminalFailureKeepTheLinkWithoutSendingAStill() throws Exception
	{
		start("timeout", WATCH, states("pending", "pending"));
		now = 60_000_000_000L;
		scheduled.remove().run();
		start("failed", WATCH, states("still"));
		assertTrue(copied.isEmpty());
		assertTrue(scheduled.isEmpty());
		for (String name : List.of("timeout", "failed")) assertEquals(WATCH, plugin.linkState(name).url);
	}

	@Test
	public void disabledPreviewsDoNotDelaySharing() throws Exception
	{
		start("optout", WATCH, null);
		start("disabled", WATCH, new ClipShare((method, url, headers, body) -> new ClipShare.Answer(404, "off"), new Gson()));
		assertEquals(List.of(WATCH, WATCH), copied);
		assertTrue(scheduled.isEmpty());
	}

	@Test
	public void oldSiteWithoutEitherEndpointStillCopiesANewReplay() throws Exception
	{
		var paths = new ArrayList<String>();
		start("dink", WATCH, new ClipShare((method, url, headers, body) -> {
			assertEquals("HEAD", method);
			paths.add(url.substring(ClipShare.SITE.length()));
			return new ClipShare.Answer(404, null);
		}, new Gson()));
		assertEquals(List.of("/embed/r/s" + TOKEN, "/embed/status"), paths);
		assertEquals(List.of(WATCH), copied);
	}

	@Test
	public void missingGuestTicketAndUnknown404DoNotReleaseTheLink() throws Exception
	{
		start("noTicket", ClipShare.SITE + "/replay/" + ID + "#claim=" + TOKEN, states());
		start("missing", WATCH, new ClipShare((method, url, headers, body) ->
			url.endsWith("/embed/status") ? new ClipShare.Answer(200, "on") : new ClipShare.Answer(404, null), new Gson()));
		assertTrue(copied.isEmpty());
		assertTrue(scheduled.isEmpty());
	}

	@Test
	public void httpReadsTheHeadHeaderAndPreservesUploadContentType() throws Exception
	{
		var http = new ClipHttp(new OkHttpClient.Builder().addInterceptor(chain -> {
			Request request = chain.request();
			if (request.method().equals("HEAD"))
			{
				assertNull(request.body());
				assertEquals(TimeUnit.SECONDS.toNanos(4), chain.call().timeout().timeoutNanos());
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
		var probe = http.send("HEAD", ClipShare.SITE + "/embed/r/s" + TOKEN, Map.of(), null);
		assertEquals("ready", probe.body);
		var post = http.send("POST", ClipShare.SITE + "/api/recordings/" + ID + "/poster",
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
		links.uploading("waiting", 0);
		links.endUploads();
		assertEquals(ClipLinks.Kind.NONE, plugin.linkState("waiting").kind);
		scheduled.remove().run();
		assertTrue(copied.isEmpty());
	}
}
