package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;

/**
 * Where each clip's link is: none yet, uploading, ready to copy, expired, or failed. Links made are kept in a small
 * file beside the clips. The stored deadline is a hint since a share can be extended or turned off elsewhere.
 * The file holds the links themselves and never leaves this computer.
 */
final class ClipLinks
{
	static final String FILE = "clip-links.json";
	/** Links kept at most; the oldest go first. */
	static final int KEPT = 50;

	enum Kind { NONE, CHECKING, ASKING, UPLOADING, READY, EXPIRED, VERIFYING, UNAVAILABLE, FAILED }

	/** The upload prompt either offers a choice or states exactly what the player is confirming. */
	enum Screen { ASK, INCLUDE, OMIT }

	@AllArgsConstructor
	static final class State
	{
		static final State NONE = new State(Kind.NONE, 0, null, 0, null);
		final Kind kind;
		final int percent;
		final String url;
		final long expiresAt;
		/** Why the upload failed, in a player's words. */
		final String reason;
		final Screen screen;
		final boolean hasMicrophone;
		final boolean voiceIncluded;

		State(Kind kind, int percent, String url, long expiresAt, String reason)
		{
			this(kind, percent, url, expiresAt, reason, null, false, false);
		}

		boolean pending()
		{
			return kind == Kind.VERIFYING || kind == Kind.CHECKING || kind == Kind.ASKING || kind == Kind.UPLOADING;
		}

		boolean permanent()
		{
			return expiresAt >= ClipShare.PERMANENT;
		}

		/** Round to the nearest day so a newly uploaded guest clip starts at seven. */
		String left(long now)
		{
			long hours = Math.max(0, (expiresAt - now) / 3_600_000L);
			if (hours >= 48) { return Math.round(hours / 24.0) + " days left"; }
			if (hours >= 1) { return hours + (hours == 1 ? " hour left" : " hours left"); }
			return "less than an hour left";
		}
	}

	/** A clip with a link: what the panel lists for it after a restart, and the link. */
	@RequiredArgsConstructor
	static final class Kept
	{
		final String name;
		final String title;
		final double seconds;
		final String url;
		@SerializedName("expires_at")
		final long expiresAt;
		/** The upload's id on the service, and for a guest link the uploader's key; both null for older links. */
		@SerializedName("recording_id")
		final String recordingId;
		@SerializedName("owner_key")
		final String ownerKey;
		/** Local track and upload choice are independent. Legacy entries have neither badge. */
		@SerializedName("has_microphone")
		final boolean hasMicrophone;
		@SerializedName("voice_included")
		final boolean voiceIncluded;
		/** Plugin-relative directory, or a marker for a session-only chooser grant. */
		String subfolder;
		/** Keep the link and its owner key even when its local clip is hidden from Recent clips. */
		boolean hidden;

		Kept(String name, String title, double seconds, String url, long expiresAt, String recordingId, String ownerKey)
		{
			this(name, title, seconds, url, expiresAt, recordingId, ownerKey, false, false);
		}

		/** The link the uploader opens: it also offers to save the clip to their account. */
		String ownLink()
		{
			return ownerKey == null ? url : url + "&key=" + ownerKey;
		}

		/** A saved preview can keep the same viewer URL. Its guest controls no longer apply. */
		Kept asShare(String id, long expiry)
		{
			if (ownerKey == null && id.equals(recordingId) && expiresAt == expiry) { return this; }
			Kept saved = new Kept(name, title, seconds, url, expiry, id, null, hasMicrophone, voiceIncluded);
			saved.subfolder = subfolder;
			saved.hidden = hidden;
			return saved;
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
		return new State(link.expiresAt > now ? Kind.READY : Kind.EXPIRED, 100, link.url, link.expiresAt,
			null, null, link.hasMicrophone, link.voiceIncluded);
	}

	/** Return an existing link or pending action, otherwise reserve this clip for a single local check. */
	synchronized State existingOrBegin(String name, long now, boolean replace)
	{
		State current = state(name, now);
		if (current.kind == Kind.NONE || current.kind == Kind.FAILED || (replace && current.kind == Kind.UNAVAILABLE))
		{
			working.put(name, new State(Kind.CHECKING, 0, null, 0, null));
			return null;
		}
		return current;
	}

	/** Only one check at a time. Even a locally expired link may have been kept on from the website. */
	synchronized Kept verifying(String name)
	{
		Kept link = kept.get(name);
		if (link == null || working.containsKey(name)) { return null; }
		working.put(name, new State(Kind.VERIFYING, 0, null, 0, null));
		return link;
	}

	/** Keep a missing link separate from a new clip. Replacing it needs an explicit action in the panel. */
	synchronized void checked(Kept previous, Kept verified)
	{
		if (kept.get(previous.name) != previous) { return; }
		if (verified == null)
		{
			working.put(previous.name, new State(Kind.UNAVAILABLE, 0, null, 0, null));
			return;
		}
		kept.put(previous.name, verified);
		working.remove(previous.name);
	}

	synchronized void asking(String name, Screen screen, boolean hasMicrophone)
	{
		working.put(name, new State(Kind.ASKING, 0, null, 0, null, screen, hasMicrophone, false));
	}

	synchronized void uploading(String name, int percent)
	{
		working.put(name, new State(Kind.UPLOADING, percent, null, 0, null));
	}

	/** Cancelling a replacement must not present the revoked URL as a working link again. */
	synchronized void cancel(String name)
	{
		State current = working.remove(name);
		if (current != null && current.kind != Kind.VERIFYING && kept.containsKey(name))
		{
			working.put(name, new State(Kind.UNAVAILABLE, 0, null, 0, null));
		}
	}

	synchronized void failed(String name, String reason)
	{
		// A failed replacement still needs an explicit choice before another upload.
		Kind kind = kept.containsKey(name) ? Kind.UNAVAILABLE : Kind.FAILED;
		working.put(name, new State(kind, 0, null, 0, reason));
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

	/** Include old deadlines so the user can check a share extended from the website after a restart. */
	synchronized List<Kept> saved()
	{
		return new ArrayList<>(kept.values());
	}

	synchronized String toJson(Gson gson)
	{
		return gson.toJson(Map.of("links", kept.values()));
	}

	/** Decode each row separately so a damaged entry cannot hide the links after it. */
	private static final class SavedLinks
	{
		JsonElement[] links;
	}

	/** Read the kept links; anything unreadable is left out rather than stopping the rest. */
	synchronized void read(String json, Gson gson)
	{
		kept.clear();
		SavedLinks saved;
		try { saved = gson.fromJson(json, SavedLinks.class); }
		catch (RuntimeException e) { return; }
		if (saved == null || saved.links == null) { return; }
		for (JsonElement element : saved.links)
		{
			if (!element.isJsonObject()) { continue; }
			JsonObject row = element.getAsJsonObject();
			// Missing numbers would otherwise be read as zero, which is a valid clip length.
			if (!row.has("seconds") || row.get("seconds").isJsonNull()
				|| !row.has("expires_at") || row.get("expires_at").isJsonNull()) { continue; }
			try
			{
				Kept link = gson.fromJson(row, Kept.class);
				if (link.name == null || link.url == null || !link.url.startsWith("https://") || !Double.isFinite(link.seconds)) { continue; }
				if (link.title == null)
				{
					Kept titled = new Kept(link.name, link.name, link.seconds, link.url, link.expiresAt,
						link.recordingId, link.ownerKey, link.hasMicrophone, link.voiceIncluded);
					titled.subfolder = link.subfolder;
					titled.hidden = link.hidden;
					link = titled;
				}
				ready(link);
			}
			catch (RuntimeException e) { /* Left out. */ }
		}
	}
}
