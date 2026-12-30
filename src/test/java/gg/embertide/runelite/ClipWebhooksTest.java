package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.CookieJar;
import okhttp3.EventListener;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

public class ClipWebhooksTest
{
	private static final String HOOK = "https://hooks.example.org/one?destination=1";
	private static final String GUEST = ReplayLink.guest("00000000-0000-4000-8000-000000000001", "v".repeat(43), true);
	private static final String ACCOUNT = ReplayLink.share("s".repeat(43));
	private final List<Call> calls = new ArrayList<>();
	private final List<Boolean> completed = new ArrayList<>();
	private final ClipWebhooks hooks = new ClipWebhooks(request ->
	{
		Call call = mock(Call.class);
		when(call.request()).thenReturn(request);
		calls.add(call);
		return call;
	});

	private static Callback callback(Call call)
	{
		ArgumentCaptor<Callback> callback = ArgumentCaptor.forClass(Callback.class);
		verify(call).enqueue(callback.capture());
		return callback.getValue();
	}

	private void respond(int index, int status) throws IOException
	{
		Call call = calls.get(index);
		callback(call).onResponse(call, new Response.Builder().request(call.request()).protocol(Protocol.HTTP_1_1)
			.code(status).message("").body(ResponseBody.create(null, "")).build());
	}

	@Test
	public void pvpAndBossKillsHaveSeparateDestinations()
	{
		assertTrue(hooks.add(HOOK, Set.of("kill")));
		assertNull(hooks.plan("pvp_kill"));
		assertTrue(hooks.add("https://second.example.org/pvp", Set.of("pvp_kill")));
		hooks.send(hooks.plan("pvp_kill"), GUEST, completed::add);
		hooks.send(hooks.plan("kill"), GUEST, completed::add);
		assertEquals(2, calls.size());
		assertEquals("second.example.org", calls.get(0).request().url().host());
		assertEquals("hooks.example.org", calls.get(1).request().url().host());
	}

	@Test
	public void onlyMatchingRoutesAtSaveTimeGetExactlyTheWatchLinkOnce() throws IOException
	{
		assertNull(hooks.plan("death"));
		Set<String> reasons = new HashSet<>(Set.of("death", "plugin"));
		assertTrue(hooks.add(HOOK, reasons));
		reasons.add("drop");
		assertNull(hooks.plan("drop"));
		assertEquals("hooks.example.org", hooks.routes().get(0).host);
		ClipWebhooks.Delivery plan = hooks.plan("plugin");
		assertTrue(hooks.add("https://second.example.org/post", Set.of("plugin")));
		assertEquals(1, hooks.destinations(plan));
		hooks.send(plan, GUEST, completed::add);
		assertEquals(0, hooks.destinations(plan));
		hooks.send(plan, GUEST, completed::add);
		assertEquals(1, calls.size());
		Request post = calls.get(0).request();
		assertEquals("POST", post.method());
		assertEquals(HOOK, post.url().toString());
		assertEquals(0, post.headers().size());
		assertTrue(post.body().isOneShot());
		assertEquals("application/json", post.body().contentType().toString());
		Buffer body = new Buffer();
		post.body().writeTo(body);
		JsonObject expected = new JsonObject();
		expected.addProperty("content", GUEST);
		assertEquals(expected, new JsonParser().parse(body.readUtf8()));
		respond(0, 204);
		assertEquals(List.of(true), completed);

		hooks.send(hooks.plan("plugin"), ACCOUNT, completed::add);
		assertEquals(3, calls.size());
		respond(2, 302);
		assertEquals(List.of(true), completed);
		respond(1, 200);
		assertEquals(List.of(true, false), completed);
	}

	@Test
	public void aGuestLinkCanCarryOnePosterBeforeTheClaimButNeverAnOwnerKey() throws IOException
	{
		String poster = "k1." + "aB-_".repeat(4) + "." + "x9_-".repeat(32);
		String path = ClipShare.SITE + "/replay/00000000-0000-4000-8000-000000000001";
		String link = path + "?poster=" + poster + "#claim=" + "v".repeat(43);
		assertTrue(hooks.add(HOOK, Set.of("pet")));
		List<String> invalid = List.of(link + "&key=owner", link.replace("#claim=", "&key=owner#claim="),
			link.replace("#claim=", "&poster=" + poster + "#claim="), link.replace("poster=", "other="),
			link.replace(poster, "missing"), link.replace(poster, poster + "%26key=owner"),
			link.substring(0, link.indexOf("#claim=")), ACCOUNT + "&poster=" + poster);
		for (String url : invalid) { hooks.send(hooks.plan("pet"), url, completed::add); }
		assertTrue(calls.isEmpty());
		assertEquals(Collections.nCopies(invalid.size(), false), completed);
		hooks.send(hooks.plan("pet"), link, completed::add);
		assertEquals(1, calls.size());
		Buffer body = new Buffer();
		calls.get(0).request().body().writeTo(body);
		JsonObject sent = new JsonParser().parse(body.readUtf8()).getAsJsonObject();
		assertEquals(Set.of("content"), sent.keySet());
		assertEquals(link, sent.get("content").getAsString());
		respond(0, 204);
		assertTrue(completed.get(invalid.size()));
	}

	@Test
	public void removingAndReaddingDoesNotReviveWaitingOrActiveDeliveries()
	{
		hooks.add(HOOK, Set.of("clip_key"));
		ClipWebhooks.Delivery old = hooks.plan("clip_key");
		hooks.send(hooks.plan("clip_key"), GUEST, completed::add);
		hooks.remove(hooks.routes().get(0));
		assertEquals(0, hooks.destinations(old));
		verify(calls.get(0)).cancel();
		hooks.add(HOOK, Set.of("clip_key"));
		hooks.send(old, ACCOUNT, completed::add);
		assertEquals(1, calls.size());
		callback(calls.get(0)).onFailure(calls.get(0), new IOException());
		assertTrue(completed.isEmpty());
		hooks.send(hooks.plan("clip_key"), ACCOUNT, completed::add);
		hooks.clear();
		verify(calls.get(1)).cancel();
		assertTrue(hooks.routes().isEmpty());
		assertNull(hooks.plan("clip_key"));
	}

	@Test
	public void invalidDestinationsAndDuplicateOrExcessRoutesAreRefused()
	{
		Set<String> reasons = Set.of("kill");
		for (String url : List.of("http://example.org", "https://localhost", "https://host.local", "https://a.internal",
			"https://127.0.0.1", "https://2130706433", "https://[::1]", "https://example.org:123",
			"https://user:password@example.org", "https://@example.org", HOOK + "#fragment", HOOK + "\n",
			"https:///example.org", "https://example.org/" + "a".repeat(2048),
			"https://example.org:443@other.org", "https://example.org\\@other.org", "https://%65xample.org/hook",
			"https://bad..example.org", "https://-bad.example.org", "https://bad-.example.org", "https://.example.org",
			"https://example.org/a b", "https://example.org/%zz", "https://example.org/\t", HOOK + "#"))
		{
			assertFalse(url, hooks.add(url, reasons));
		}
		assertFalse(hooks.add(HOOK, Set.of()));
		assertFalse(hooks.add(HOOK, Set.of("other")));
		assertTrue(hooks.add(HOOK, reasons));
		assertFalse(hooks.add(HOOK, Set.of("level")));
		for (int i = 1; i < ClipWebhooks.LIMIT; i++) assertTrue(hooks.add(HOOK + i, reasons));
		assertFalse(hooks.add(HOOK + "extra", reasons));
		assertTrue(calls.isEmpty());
	}

	@Test
	public void acceptsExplicitHttpsAndPreservesEncodedWebhookParameters()
	{
		assertTrue(hooks.add("HTTPS://Hooks.Example.org:443/post%20here?key=a%23b%40c", Set.of("kill")));
		hooks.send(hooks.plan("kill"), GUEST, completed::add);
		assertEquals("https://hooks.example.org/post%20here?key=a%23b%40c", calls.get(0).request().url().toString());
	}

	@Test
	public void privateOrUnrelatedLinksCannotBeSentAndNetworkErrorsAreIsolated()
	{
		hooks.add(HOOK, Set.of("pet"));
		List<String> invalid = List.of("https://example.org/watch/?share=other", GUEST + "&owner=private", GUEST + "#key=private",
			GUEST + "?poster=bad", GUEST.replace("/r/p", "/r/x"), ACCOUNT + "/extra",
			ACCOUNT + "#owner=private", "file:///replay.e4d", ClipShare.SITE + "/connect#code=private");
		for (String url : invalid)
		{
			hooks.send(hooks.plan("pet"), url, completed::add);
		}
		assertTrue(calls.isEmpty());
		hooks.send(hooks.plan("pet"), ACCOUNT, completed::add);
		callback(calls.get(0)).onFailure(calls.get(0), new IOException("private URL"));
		ClipWebhooks rejected = new ClipWebhooks(request -> { throw new IllegalStateException("dispatcher stopped"); });
		rejected.add(HOOK, Set.of("plugin"));
		rejected.send(rejected.plan("plugin"), ACCOUNT, completed::add);
		assertEquals(Collections.nCopies(invalid.size() + 2, false), completed);
		rejected.send(rejected.plan("plugin"), ACCOUNT, ok -> { throw new IllegalStateException("panel closed"); });
	}

	@Test
	public void clientCarriesNoLoginLoggingProxyOrRetrySettings()
	{
		OkHttpClient source = new OkHttpClient.Builder().addInterceptor(chain -> { throw new AssertionError(); })
			.addNetworkInterceptor(chain -> { throw new AssertionError(); }).build();
		OkHttpClient client = new ClipHttp(source).webhooks();
		assertTrue(client.interceptors().isEmpty());
		assertTrue(client.networkInterceptors().isEmpty());
		assertEquals(1, source.interceptors().size());
		assertSame(Proxy.NO_PROXY, client.proxy());
		assertSame(Authenticator.NONE, client.authenticator());
		assertSame(Authenticator.NONE, client.proxyAuthenticator());
		assertSame(CookieJar.NO_COOKIES, client.cookieJar());
		assertSame(EventListener.NONE, client.eventListenerFactory().create(mock(Call.class)));
		assertNull(client.cache());
		assertNotSame(source.connectionPool(), client.connectionPool());
		assertNotSame(source.dispatcher(), client.dispatcher());
		assertNotSame(source.dns(), client.dns());
		assertFalse(client.followRedirects());
		assertFalse(client.followSslRedirects());
		assertFalse(client.retryOnConnectionFailure());
		assertTrue(client.callTimeoutMillis() > 0 && client.callTimeoutMillis() <= 10000);
	}

	@Test
	public void privateSpecialAndMixedDnsAnswersFailClosed() throws UnknownHostException
	{
		// Numeric literals only. No resolver or HTTP requests are used in these tests.
		List<InetAddress> addresses = List.of(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("2606:4700::1111"));
		assertSame(addresses, ClipHttp.publicAddresses(addresses));
		assertThrows(UnknownHostException.class, () -> ClipHttp.publicAddresses(List.of()));
		for (String ip : List.of("0.0.0.0", "127.0.0.1", "10.0.0.1", "169.254.169.254", "192.168.0.1", "172.31.0.1",
			"100.64.0.1", "198.19.0.1", "192.0.2.1", "224.0.0.1", "240.0.0.1", "::1", "fc00::1", "fe80::1",
			"::ffff:127.0.0.1", "2001:db8::1", "2002:7f00:1::1", "64:ff9b::1", "ff00::1"))
		{
			InetAddress invalid = InetAddress.getByName(ip);
			assertThrows(ip, UnknownHostException.class, () -> ClipHttp.publicAddresses(List.of(addresses.get(0), invalid)));
		}
	}
}
