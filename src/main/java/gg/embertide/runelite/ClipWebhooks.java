package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.ConnectionPool;
import okhttp3.CookieJar;
import okhttp3.Dispatcher;
import okhttp3.Dns;
import okhttp3.EventListener;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/** Session-only routes for new watch links. A route cannot request an upload or see a saved file. */
final class ClipWebhooks
{
	static final int LIMIT = 4;
	private static final int MAX_PENDING = 16;
	static final List<String> REASONS = List.of("clip_key", "death", "drop", "level", "pet", "collection_log", "kill",
		ClipTriggers.PVP_KILL, "plugin");
	private static final Pattern WATCH = Pattern.compile(Pattern.quote(ClipShare.SITE)
		+ "/(?:watch/\\?share=[A-Za-z0-9_-]+|replay/[A-Za-z0-9_-]+(?:\\?poster=" + ClipShare.POSTER_PATTERN + ")?#claim=[A-Za-z0-9_-]+)");

	/** Identity is the permission. Adding the same endpoint again creates a new permission. */
	static final class Route
	{
		final String host;
		final Set<String> reasons;

		private Route(String host, Set<String> reasons)
		{
			this.host = host;
			this.reasons = Set.copyOf(reasons);
		}
	}

	static final class Delivery
	{
		private final List<Route> routes;
		private boolean sent;

		private Delivery(List<Route> routes) { this.routes = routes; }
	}

	// Only this live map holds the endpoint paths and queries. Never include them in UI, logs or errors.
	private final Map<Route, HttpUrl> endpoints = new LinkedHashMap<>();
	private final Map<Call, Route> running = new IdentityHashMap<>();
	private final Call.Factory calls;

	ClipWebhooks(OkHttpClient client)
	{
		this((Call.Factory) isolated(client));
	}

	ClipWebhooks(Call.Factory calls) { this.calls = calls; }

	static OkHttpClient isolated(OkHttpClient client)
	{
		OkHttpClient.Builder builder = client.newBuilder();
		builder.interceptors().clear();
		builder.networkInterceptors().clear();
		return builder.eventListener(EventListener.NONE).dispatcher(new Dispatcher()).connectionPool(new ConnectionPool())
			.proxy(Proxy.NO_PROXY).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
			.cookieJar(CookieJar.NO_COOKIES).cache(null).followRedirects(false).followSslRedirects(false)
			.retryOnConnectionFailure(false).callTimeout(10, TimeUnit.SECONDS).connectTimeout(5, TimeUnit.SECONDS)
			.readTimeout(5, TimeUnit.SECONDS).writeTimeout(5, TimeUnit.SECONDS)
			.dns(host -> publicAddresses(Dns.SYSTEM.lookup(host))).build();
	}

	synchronized boolean add(String url, Set<String> reasons)
	{
		if (endpoints.size() >= LIMIT || reasons == null || reasons.isEmpty()
			|| reasons.stream().anyMatch(reason -> reason == null || !REASONS.contains(reason))) return false;
		HttpUrl parsed = endpoint(url);
		if (parsed == null || endpoints.containsValue(parsed)) return false;
		endpoints.put(new Route(parsed.host(), reasons), parsed);
		return true;
	}

	synchronized List<Route> routes() { return List.copyOf(endpoints.keySet()); }

	synchronized int destinations(Delivery plan)
	{
		if (plan == null || plan.sent) return 0;
		int count = 0;
		for (Route route : plan.routes) { if (endpoints.containsKey(route)) count++; }
		return count;
	}

	synchronized void remove(Route route)
	{
		endpoints.remove(route);
		for (Call call : new ArrayList<>(running.keySet()))
		{
			if (running.get(call) == route) call.cancel();
		}
	}

	synchronized void clear()
	{
		endpoints.clear();
		for (Call call : new ArrayList<>(running.keySet())) call.cancel();
	}

	/** At save time, remember which routes could receive a later, user-approved upload. */
	synchronized Delivery plan(String reason)
	{
		if (reason == null) return null;
		List<Route> routes = new ArrayList<>();
		for (Route route : endpoints.keySet())
		{
			if (route.reasons.contains(reason)) routes.add(route);
		}
		return routes.isEmpty() ? null : new Delivery(routes);
	}

	/** Asynchronous, at most once per saved clip. A delivery failure never changes the upload result. */
	synchronized void send(Delivery plan, String watchUrl, Consumer<Boolean> done)
	{
		if (plan == null || plan.sent) return;
		plan.sent = true;
		plan.routes.retainAll(endpoints.keySet());
		if (plan.routes.isEmpty()) return;
		if (watchUrl == null || watchUrl.length() > 2048 || !WATCH.matcher(watchUrl).matches()
			|| running.size() + plan.routes.size() > MAX_PENDING)
		{
			report(done, false);
			return;
		}
		Batch batch = new Batch(plan.routes, done);
		JsonObject message = new JsonObject();
		message.addProperty("content", watchUrl);
		byte[] body = message.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
		for (Route route : plan.routes)
		{
			Call call = null;
			try
			{
				Request request = new Request.Builder().url(endpoints.get(route)).post(new RequestBody()
				{
					@Override public MediaType contentType() { return MediaType.parse("application/json"); }
					@Override public long contentLength() { return body.length; }
					@Override public void writeTo(BufferedSink sink) throws IOException { sink.write(body); }
					// Also refuse HTTP follow-ups such as 503 with Retry-After zero.
					@Override public boolean isOneShot() { return true; }
				}).build();
				call = calls.newCall(request);
				running.put(call, route);
				call.enqueue(batch);
			}
			catch (RuntimeException e)
			{
				running.remove(call);
				batch.finish(route, false);
			}
		}
	}

	private static void report(Consumer<Boolean> done, boolean success)
	{
		// A closed panel must not fail a successful upload or cause OkHttp to log the request.
		try { done.accept(success); }
		catch (RuntimeException ignored) { }
	}

	private final class Batch implements Callback
	{
		private final List<Route> routes;
		private final Consumer<Boolean> done;
		private final Set<Route> failures = new HashSet<>();
		private int remaining;

		Batch(List<Route> routes, Consumer<Boolean> done)
		{
			this.routes = routes;
			this.done = done;
			remaining = routes.size();
		}

		@Override public void onFailure(Call call, IOException error) { complete(call, false); }

		@Override public void onResponse(Call call, Response response)
		{
			boolean ok;
			try (Response result = response) { ok = result.isSuccessful(); }
			catch (RuntimeException e) { ok = false; }
			complete(call, ok);
		}

		private void complete(Call call, boolean success)
		{
			synchronized (ClipWebhooks.this)
			{
				Route route = running.remove(call);
				if (route != null) finish(route, success);
			}
		}

		private void finish(Route route, boolean success)
		{
			if (!success) failures.add(route);
			if (--remaining == 0 && !Collections.disjoint(routes, endpoints.keySet()))
			{
				report(done, Collections.disjoint(failures, endpoints.keySet()));
			}
		}
	}

	private static HttpUrl endpoint(String url)
	{
		if (url == null || url.length() > 2048) return null;
		URI uri;
		try { uri = URI.create(url); }
		catch (IllegalArgumentException e) { return null; }
		if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
			|| uri.getRawFragment() != null || (uri.getPort() != -1 && uri.getPort() != 443)) return null;
		HttpUrl parsed = HttpUrl.parse(url);
		if (parsed == null || !parsed.host().equalsIgnoreCase(uri.getHost())) return null;
		String host = parsed.host();
		if (host.length() > 253 || !host.matches("[a-z0-9.-]+\\.[a-z][a-z0-9-]*")
			|| host.matches(".*\\.(?:localhost|localdomain|local|internal|lan|home|arpa|onion)")) return null;
		return parsed;
	}

	/** Check the actual addresses OkHttp connects to. Reject mixed answers and avoid a second DNS lookup. */
	static List<InetAddress> publicAddresses(List<InetAddress> addresses) throws UnknownHostException
	{
		if (addresses.isEmpty()) throw new UnknownHostException();
		for (InetAddress address : addresses)
		{
			byte[] bytes = address.getAddress();
			int first = bytes[0] & 255, second = bytes[1] & 255, third = bytes[2] & 255;
			if (bytes.length == 4)
			{
				if (address.isSiteLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
					|| first == 0 || first >= 224 || (first == 100 && second >= 64 && second < 128)
					|| (first == 192 && ((second == 0 && (third == 0 || third == 2)) || (second == 88 && third == 99)))
					|| (first == 198 && (second == 18 || second == 19 || (second == 51 && third == 100)))
					|| (first == 203 && second == 0 && third == 113)) throw new UnknownHostException();
			}
			// Global IPv6 unicast only, excluding transition, special-use and documentation ranges.
			else if (first < 0x20 || first > 0x3f || (first == 0x20 && second == 2)
				|| (first == 0x20 && second == 1 && (third < 2 || (third == 0xd && (bytes[3] & 255) == 0xb8)))
				|| (first == 0x3f && second == 0xff && third < 16)) throw new UnknownHostException();
		}
		return addresses;
	}
}
