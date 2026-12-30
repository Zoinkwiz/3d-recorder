package gg.embertide.runelite;

import com.google.gson.*;
import com.google.gson.annotations.SerializedName;
import java.util.*;
import lombok.*;

final class ClipLinks {
	static final String FILE="clip-links.json";
	static final int KEPT=50;

	enum Kind { NONE, CHECKING, ASKING, UPLOADING, PREPARING, READY, EXPIRED, VERIFYING, UNAVAILABLE, FAILED }

	enum Screen { ASK, INCLUDE, OMIT }

	@AllArgsConstructor
	static final class State {
		static final State NONE=new State(Kind.NONE,0,null,0,null);
		final Kind kind;
		final int percent;
		final String url;
		final long expiresAt;
		final String reason;
		final Screen screen;
		final boolean hasMicrophone, voiceIncluded;

		State(Kind kind, int percent, String url, long expiresAt, String reason){
			this(kind, percent, url, expiresAt, reason, null, false, false);
		}

		boolean pending(){
			return kind == Kind.VERIFYING || kind == Kind.CHECKING || kind == Kind.ASKING || kind == Kind.UPLOADING || kind == Kind.PREPARING;
		}

		boolean permanent(){ return expiresAt >= ClipShare.PERMANENT; }

		String left(long now){
			long hours=Math.max(0, (expiresAt-now)/3_600_000L);
			if(hours>=48) return Math.round(hours/24.0) + " days left";
			if(hours>=1) return hours+(hours==1 ? " hour left" : " hours left");
			return "less than an hour left";
		}
	}

	@RequiredArgsConstructor
	static final class Kept {
		final String name, title;
		final double seconds;
		final String url;
		@SerializedName("expires_at")
		final long expiresAt;

		@SerializedName("recording_id")
		final String recordingId;
		@SerializedName("owner_key")
		final String ownerKey;

		@SerializedName("has_microphone")
		final boolean hasMicrophone;
		@SerializedName("voice_included")
		final boolean voiceIncluded;
		String subfolder;
		boolean hidden;

		Kept(String name, String title, double seconds, String url, long expiresAt, String recordingId, String ownerKey){
			this(name, title, seconds, url, expiresAt, recordingId, ownerKey, false, false);
		}

		String ownLink(){ return ReplayLink.savePage(url,ownerKey); }

		Kept asShare(String id, long expiry){
			if(ownerKey == null && id.equals(recordingId) && expiresAt == expiry) return this;
			var saved=new Kept(name, title, seconds, url, expiry, id, null, hasMicrophone, voiceIncluded);
			saved.subfolder=subfolder;
			saved.hidden=hidden;
			return saved;
		}
	}

	private final Map<String, Kept> kept=new LinkedHashMap<>();
	private final Map<String, State> working=new LinkedHashMap<>();

	synchronized State state(String name, long now){
		var live=working.get(name);
		if(live != null) return live;
		var link=kept.get(name);
		if(link == null) return State.NONE;
		return new State(link.expiresAt > now ? Kind.READY : Kind.EXPIRED, 100, link.url, link.expiresAt,
			null, null, link.hasMicrophone, link.voiceIncluded);
	}

	synchronized State existingOrBegin(String name, long now, boolean replace){
		State current=state(name,now);
		if(current.kind == Kind.NONE || current.kind == Kind.FAILED || (replace && current.kind == Kind.UNAVAILABLE)){
			working.put(name, new State(Kind.CHECKING,0,null,0,null));
			return null;
		}
		return current;
	}

	synchronized Kept verifying(String name){
		var link=kept.get(name);
		if(link == null || working.containsKey(name)) return null;
		working.put(name, new State(Kind.VERIFYING,0,null,0,null));
		return link;
	}

	synchronized void checked(Kept previous, Kept verified){
		if(kept.get(previous.name) != previous) return;
		if(verified == null){
			working.put(previous.name, new State(Kind.UNAVAILABLE, 0, null, 0, null));
			return;
		}
		kept.put(previous.name,verified);
		working.remove(previous.name);
	}

	synchronized void asking(String name, Screen screen, boolean hasMicrophone){
		working.put(name, new State(Kind.ASKING, 0, null, 0, null, screen, hasMicrophone, false));
	}

	synchronized void uploading(String name, int percent){
		working.put(name, new State(Kind.UPLOADING, percent, null, 0, null));
	}

	synchronized void cancel(String name){
		State current=working.remove(name);
		if(current != null && current.kind != Kind.VERIFYING && kept.containsKey(name)){
			working.put(name, new State(Kind.UNAVAILABLE, 0, null, 0, null));
		}
	}

	synchronized void failed(String name, String reason){
		Kind kind=kept.containsKey(name) ? Kind.UNAVAILABLE : Kind.FAILED;
		working.put(name, new State(kind,0,null,0,reason));
	}

	synchronized void preparing(Kept link) {
		ready(link);
		working.put(link.name, new State(Kind.PREPARING, 100, null, 0, null));
	}

	synchronized void endUploads() {
		working.values().removeIf(s -> s.kind == Kind.PREPARING);
		for(String name : new ArrayList<>(working.keySet())){
			if(working.get(name).kind==Kind.UPLOADING) cancel(name);
		}
	}

	synchronized void ready(Kept link){
		working.remove(link.name);
		kept.remove(link.name);
		kept.put(link.name,link);
		while(kept.size() > KEPT) kept.remove(kept.keySet().iterator().next());
	}

	synchronized Kept kept(String name){
		return kept.get(name);
	}

	synchronized void forget(String name){
		kept.remove(name);
		working.remove(name);
	}

	synchronized List<Kept> saved(){
		return new ArrayList<>(kept.values());
	}

	synchronized String toJson(Gson gson){
		return gson.toJson(Map.of("links", kept.values()));
	}

	private static final class SavedLinks { JsonElement[] links; }

	synchronized void read(String json, Gson gson){
		kept.clear();
		SavedLinks saved;
		try { saved=gson.fromJson(json,SavedLinks.class); } catch(RuntimeException e){ return; }
		if(saved == null || saved.links == null) return;
		for(var element : saved.links){
			if(!element.isJsonObject()) continue;
			var row=element.getAsJsonObject();

			if(!row.has("seconds") || row.get("seconds").isJsonNull()
				|| !row.has("expires_at") || row.get("expires_at").isJsonNull()){ continue; }
			try {
				if (!row.has("title") || row.get("title").isJsonNull()) row.add("title", row.get("name"));
				Kept link=gson.fromJson(row,Kept.class);
				if(link.name == null || link.url == null || !link.url.startsWith("https://") || !Double.isFinite(link.seconds)){ continue; }
				ready(link);
			} catch(RuntimeException e){ /* Left out. */ }
		}
	}
}
