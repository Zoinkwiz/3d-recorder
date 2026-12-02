package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where each clip's link is: none yet, uploading, ready to copy, expired, or failed. Links made are kept in a small
 * file beside the clips, so a clip keeps its link after the client closes and asking again copies the same one,
 * until it expires. The file holds the links themselves; it never leaves this computer.
 */
final class ClipLinks
{
	static final String FILE = "clip-links.json";
	/** Links kept at most; the oldest go first. */
	static final int KEPT = 50;

	/** ASKING: waiting for the player, in the side panel, to agree to the upload or say whether it shows their interface. */
	enum Kind { NONE, ASKING, UPLOADING, READY, EXPIRED, FAILED }

	static final class State
	{
		static final State NONE = new State(Kind.NONE, 0, null, 0, null);
		final Kind kind;
		final int percent;
		final String url;
		final long expiresAt;
		/** Why the upload failed, in a player's words. */
		final String reason;
		/** While asking: whether the question includes showing the player's interface. */
		final boolean screen;

		State(Kind kind, int percent, String url, long expiresAt, String reason)
		{
			this(kind, percent, url, expiresAt, reason, false);
		}

		State(Kind kind, int percent, String url, long expiresAt, String reason, boolean screen)
		{
			this.screen = screen;
			this.kind = kind;
			this.percent = percent;
			this.url = url;
			this.expiresAt = expiresAt;
			this.reason = reason;
		}

		/** "6 days left", "5 hours left", "less than an hour left". */
		String left(long now)
		{
			long hours = Math.max(0, (expiresAt - now) / 3_600_000L);
			if (hours >= 48) { return (hours / 24) + " days left"; }
			if (hours >= 1) { return hours + (hours == 1 ? " hour left" : " hours left"); }
			return "less than an hour left";
		}
	}

	/** A clip with a link: what the panel lists for it after a restart, and the link. */
	static final class Kept
	{
		final String name;
		final String title;
		final double seconds;
		final String url;
		final long expiresAt;
		/** The upload's id on the service, and for a guest link the uploader's key; both null for older links. */
		final String recordingId;
		final String ownerKey;

		Kept(String name, String title, double seconds, String url, long expiresAt)
		{
			this(name, title, seconds, url, expiresAt, null, null);
		}

		Kept(String name, String title, double seconds, String url, long expiresAt, String recordingId, String ownerKey)
		{
			this.name = name;
			this.title = title;
			this.seconds = seconds;
			this.url = url;
			this.expiresAt = expiresAt;
			this.recordingId = recordingId;
			this.ownerKey = ownerKey;
		}

		/** The link the uploader opens: it also offers to save the clip to their account. */
		String ownLink()
		{
			return ownerKey == null ? url : url + "&key=" + ownerKey;
		}
	}

	private final Map<String, Kept> kept = new LinkedHashMap<>();
	private final Map<String, State> working = new LinkedHashMap<>();

	synchronized State state(String name, long now)
	{
		State live = working.get(name);
		if (live != null) { return live; }
		Kept link = kept.get(name);
		if (link == null) { return State.NONE; }
		return new State(link.expiresAt > now ? Kind.READY : Kind.EXPIRED, 100, link.url, link.expiresAt, null);
	}

	synchronized void asking(String name, boolean screen)
	{
		working.put(name, new State(Kind.ASKING, 0, null, 0, null, screen));
	}

	synchronized void uploading(String name, int percent)
	{
		working.put(name, new State(Kind.UPLOADING, percent, null, 0, null));
	}

	/** Nothing was made after all (the player cancelled): back to what is kept. */
	synchronized void cancel(String name)
	{
		working.remove(name);
	}

	synchronized void failed(String name, String reason)
	{
		working.put(name, new State(Kind.FAILED, 0, null, 0, reason));
	}

	/** The upload is done: its link is kept, and the oldest beyond KEPT are let go. */
	synchronized void ready(Kept link)
	{
		working.remove(link.name);
		kept.remove(link.name);
		kept.put(link.name, link);
		while (kept.size() > KEPT) { kept.remove(kept.keySet().iterator().next()); }
	}

	/** A clip's kept link, or null. */
	synchronized Kept kept(String name)
	{
		return kept.get(name);
	}

	/** The link was deleted: the clip has none again. */
	synchronized void forget(String name)
	{
		kept.remove(name);
		working.remove(name);
	}

	/** Clips whose link still works, oldest first, for the panel to list after a restart. */
	synchronized List<Kept> live(long now)
	{
		List<Kept> out = new ArrayList<>();
		for (Kept link : kept.values()) { if (link.expiresAt > now) { out.add(link); } }
		return out;
	}

	synchronized String toJson(Gson gson)
	{
		JsonArray links = new JsonArray();
		for (Kept link : kept.values())
		{
			JsonObject row = new JsonObject();
			row.addProperty("name", link.name);
			row.addProperty("title", link.title);
			row.addProperty("seconds", link.seconds);
			row.addProperty("url", link.url);
			row.addProperty("expires_at", link.expiresAt);
			if (link.recordingId != null) { row.addProperty("recording_id", link.recordingId); }
			if (link.ownerKey != null) { row.addProperty("owner_key", link.ownerKey); }
			links.add(row);
		}
		JsonObject out = new JsonObject();
		out.add("links", links);
		return gson.toJson(out);
	}

	/** Read the kept links; anything unreadable is left out rather than stopping the rest. */
	synchronized void read(String json, Gson gson)
	{
		kept.clear();
		JsonObject root;
		try { root = gson.fromJson(json, JsonObject.class); }
		catch (RuntimeException e) { return; }
		JsonElement links = root == null ? null : root.get("links");
		if (links == null || !links.isJsonArray()) { return; }
		for (JsonElement element : links.getAsJsonArray())
		{
			if (!element.isJsonObject()) { continue; }
			JsonObject row = element.getAsJsonObject();
			try
			{
				String name = row.get("name").getAsString(), url = row.get("url").getAsString();
				if (!url.startsWith("https://")) { continue; }
				String title = row.has("title") && !row.get("title").isJsonNull() ? row.get("title").getAsString() : name;
				String recording = row.has("recording_id") ? row.get("recording_id").getAsString() : null;
				String key = row.has("owner_key") ? row.get("owner_key").getAsString() : null;
				ready(new Kept(name, title, row.get("seconds").getAsDouble(), url, row.get("expires_at").getAsLong(), recording, key));
			}
			catch (RuntimeException e) { /* Left out. */ }
		}
	}
}
