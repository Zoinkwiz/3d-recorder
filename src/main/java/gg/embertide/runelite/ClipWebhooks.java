package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.function.Consumer;
import okhttp3.*;
import okio.BufferedSink;

final class ClipWebhooks {
	static final int LIMIT=4;
	private static final int MAX_PENDING=16;
	static final List<String> REASONS=List.of("clip_key", "death", "drop", "level", "pet", "collection_log", "kill",
		ClipTriggers.PVP_KILL, "plugin", ClipTriggers.DINK);

	static final class Route {
		final String host;
		final Set<String> reasons;

		private Route(String host, Set<String> reasons){
			this.host=host;
			this.reasons=Set.copyOf(reasons);
		}
	}

	static final class Delivery {
		private final List<Route> routes;
		private boolean sent;

		private Delivery(List<Route> routes){ this.routes=routes; }
	}

	private final Map<Route, HttpUrl> endpoints=new LinkedHashMap<>();
	private final Map<Call, Route> running=new IdentityHashMap<>();
	private final Call.Factory calls;

	ClipWebhooks(Call.Factory calls){ this.calls=calls; }

	synchronized boolean add(String url, Set<String> reasons){
		if(endpoints.size() >= LIMIT || reasons == null || reasons.isEmpty()
			|| reasons.stream().anyMatch(reason -> reason == null || !REASONS.contains(reason))) return false;
		HttpUrl parsed=endpoint(url);
		if(parsed == null || endpoints.containsValue(parsed)) return false;
		endpoints.put(new Route(parsed.host(), reasons), parsed);
		return true;
	}

	synchronized List<Route> routes(){ return List.copyOf(endpoints.keySet()); }

	synchronized int destinations(Delivery plan){
		if(plan == null || plan.sent) return 0;
		int count=0;
		for(var route : plan.routes){ if(endpoints.containsKey(route)) count++; }
		return count;
	}

	synchronized void remove(Route route){
		endpoints.remove(route);
		for(var call : new ArrayList<>(running.keySet())){
			if(running.get(call) == route) call.cancel();
		}
	}

	synchronized void clear(){
		endpoints.clear();
		for(var call : new ArrayList<>(running.keySet())) call.cancel();
	}

	Delivery plan(String reason) { return plan(reason, false); }

	synchronized Delivery plan(String reason, boolean includesDink) {
		if(reason == null) return null;
		List<Route> routes=new ArrayList<>();
		for(var route : endpoints.keySet()){
			if (route.reasons.contains(reason) || (includesDink && route.reasons.contains(ClipTriggers.DINK))) routes.add(route);
		}
		return routes.isEmpty() ? null : new Delivery(routes);
	}

	synchronized void send(Delivery plan, String watchUrl, Consumer<Boolean> done){
		if(plan == null || plan.sent) return;
		plan.sent=true;
		plan.routes.retainAll(endpoints.keySet());
		if(plan.routes.isEmpty()) return;
		if(watchUrl == null || watchUrl.length()>2048 || ReplayLink.read(watchUrl) == null
			|| running.size()+plan.routes.size() > MAX_PENDING){
			report(done,false);
			return;
		}
		var batch=new Batch(plan.routes,done);
		var message=new JsonObject();
		message.addProperty("content",watchUrl);
		byte[] body=message.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
		for(var route : plan.routes){
			Call call=null;
			try {
				Request request=new Request.Builder().url(endpoints.get(route)).post(new RequestBody(){
					@Override public MediaType contentType(){ return MediaType.parse("application/json"); }
					@Override public long contentLength(){ return body.length; }
					@Override public void writeTo(BufferedSink sink) throws IOException { sink.write(body); }

					@Override public boolean isOneShot(){ return true; }
				}).build();
				call=calls.newCall(request);
				running.put(call,route);
				call.enqueue(batch);
			} catch(RuntimeException e){
				running.remove(call);
				batch.finish(route,false);
			}
		}
	}

	private static void report(Consumer<Boolean> done, boolean success){
		try { done.accept(success); } catch(RuntimeException ignored){ }
	}

	private final class Batch implements Callback {
		private final List<Route> routes;
		private final Consumer<Boolean> done;
		private final Set<Route> failures=new HashSet<>();
		private int remaining;

		Batch(List<Route> routes, Consumer<Boolean> done){
			this.routes=routes;
			this.done=done;
			remaining=routes.size();
		}

		@Override public void onFailure(Call call, IOException error){ complete(call,false); }

		@Override public void onResponse(Call call, Response response){
			boolean ok;
			try (Response result=response){ ok=result.isSuccessful(); }
			catch(RuntimeException e){ ok=false; }
			complete(call,ok);
		}

		private void complete(Call call, boolean success){
			synchronized (ClipWebhooks.this){
				Route route=running.remove(call);
				if(route != null) finish(route,success);
			}
		}

		private void finish(Route route, boolean success){
			if(!success) failures.add(route);
			if(--remaining==0 && !Collections.disjoint(routes, endpoints.keySet())){
				report(done, Collections.disjoint(failures, endpoints.keySet()));
			}
		}
	}

	// Check the literal authority before OkHttp can normalize escapes, slashes or empty credentials.
	private static final Pattern HTTPS=Pattern.compile("(?i)https://([a-z0-9.-]{1,253})(?::443)?(?=[/?]|\\z)");
	private static final Pattern INVALID=Pattern.compile("[\\p{Cc}\\p{Z}#\\\\<>\"{}|^`]|%(?![0-9a-fA-F]{2})");

	private static HttpUrl endpoint(String url){
		if(url==null || url.length()>2048 || INVALID.matcher(url).find()) return null;
		var authority=HTTPS.matcher(url);
		if(!authority.lookingAt()) return null;
		var parsed=HttpUrl.parse(url);
		if(parsed==null || !parsed.isHttps() || parsed.port()!=443
			|| !parsed.host().equalsIgnoreCase(authority.group(1))) return null;
		String host=parsed.host();
		if(!host.matches(".*\\.[a-z][a-z0-9-]*")
			|| host.matches(".*\\.(?:localhost|localdomain|local|internal|lan|home|arpa|onion)")) return null;
		for(String label : host.split("\\.")){
			if(label.isEmpty() || label.length()>63 || label.startsWith("-") || label.endsWith("-")) return null;
		}
		return parsed;
	}
}
