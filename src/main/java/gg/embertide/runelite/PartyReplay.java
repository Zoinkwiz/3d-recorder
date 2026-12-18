package gg.embertide.runelite;

import gg.embertide.runelite.viewer.PartyClip;
import gg.embertide.runelite.viewer.Viewer;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.runelite.client.party.PartyMember;
import net.runelite.client.party.PartyService;
import net.runelite.client.util.Filepath;
import static gg.embertide.runelite.EmbertideReplayMessage.*;

/** One opt-in replay per client. State transitions run on the client thread, never the websocket thread. */
final class PartyReplay
{
	private static final long MIN_SYNC_MS = 200, PLAYING_SYNC_MS = 2_000, PAUSED_SYNC_MS = 6_000;
	private static final long HOST_TIMEOUT_MS = 15_000;
	// Stop a missed UNFOLLOW from keeping the host broadcasting indefinitely.
	private static final long RENEW_FOLLOW_MS = 40_000, FOLLOW_TIMEOUT_MS = 90_000;

	enum Stage { IDLE, UPLOADING, HOST, INVITED, WAITING, SOLO, FOLLOWING, NOTICE }

	static final class View
	{
		final Stage stage;
		final String text;

		View(Stage stage, String text)
		{
			this.stage = stage;
			this.text = text;
		}
	}

	/** The exact audience the host agrees to. No new viewers can join an existing invitation. */
	static final class Audience
	{
		final long party, local;
		final Set<Long> peers;

		Audience(long party, long local, Set<Long> peers)
		{
			this.party = party;
			this.local = local;
			this.peers = Set.copyOf(peers);
		}
	}

	private static final class Guest
	{
		long nextRequest, followUntil;
		boolean granted;
	}

	private static final class Session
	{
		final String id;
		final long party, local, host;
		final Map<Long, Guest> guests = new HashMap<>();
		long selection, controls, sequence, lastSent, lastHeard, requested;
		boolean follow, downloading, syncRequested, lastPlaying;
		PartyGrant request;
		volatile boolean cancelled;
		volatile PartyMedia.Upload upload;
		final AtomicBoolean removing = new AtomicBoolean();
		PartyClip clip;

		Session(Audience audience, String id, long host, long selection)
		{
			this.id = id;
			this.host = host;
			this.selection = selection;
			party = audience.party;
			local = audience.local;
			if (hosting())
			{
				for (long peer : audience.peers) guests.put(peer, new Guest());
			}
		}

		boolean hosting() { return host == local; }
		String context(long recipient) { return id + "/" + host + "/" + recipient; }
	}

	private final PartyService party;
	private final Viewer viewer;
	private final PartyMedia media;
	private final Executor network, client;
	private final Consumer<String> toast;
	private final BiConsumer<String, String> chat;
	private final LongSupplier millis;
	private Session current;
	private long nextTick, nextInvite;
	private volatile boolean closed;
	private volatile View view = new View(Stage.IDLE, "");
	private volatile Audience audience;

	PartyReplay(PartyService party, Viewer viewer, PartyMedia media, Executor network, Executor client,
		Consumer<String> toast, BiConsumer<String, String> chat, LongSupplier millis)
	{
		this.party = party;
		this.viewer = viewer;
		this.media = media;
		this.network = network;
		this.client = client;
		this.toast = toast;
		this.chat = chat;
		this.millis = millis;
	}

	View view() { return view; }
	Audience audience() { return audience; }

	private void show(Stage stage, String text)
	{
		view = new View(stage, text);
	}

	private Audience members()
	{
		PartyMember me = party.getLocalMember();
		if (!party.isInParty() || me == null) return null;
		Set<Long> peers = new HashSet<>();
		for (PartyMember member : party.getMembers().toArray(new PartyMember[0]))
		{
			if (member != null && member.getMemberId() != me.getMemberId()) peers.add(member.getMemberId());
		}
		Audience last = audience;
		if (last != null && last.party == party.getPartyId() && last.local == me.getMemberId() && peers.equals(last.peers)) return last;
		return new Audience(party.getPartyId(), me.getMemberId(), peers);
	}

	private boolean present(Session s)
	{
		PartyMember me = party.getLocalMember();
		return !closed && current == s && party.isInParty() && party.getPartyId() == s.party
			&& me != null && me.getMemberId() == s.local && (s.hosting() || party.getMemberById(s.host) != null);
	}

	/** Called only after the host's explicit per-clip confirmation. */
	void share(Audience confirmed, Filepath file)
	{
		if (closed || current != null) return;
		if (confirmed == null || confirmed.peers.isEmpty() || members() != confirmed)
		{
			show(Stage.NOTICE, "The party changed. Check your members and share again.");
			return;
		}
		Session s = new Session(confirmed, UUID.randomUUID().toString(), confirmed.local, viewer.selection());
		current = s;
		show(Stage.UPLOADING, "Preparing the scene for your party…");
		network.execute(() ->
		{
			if (s.cancelled) return;
			try
			{
				s.upload = media.upload(file, () -> s.cancelled);
				// If the host left while the upload was completing, retire the copy here.
				// The plugin worker may already be winding down.
				if (s.cancelled) remove(s);
				else client.execute(() -> hosted(s));
			}
			catch (Exception e)
			{
				client.execute(() -> {
					if (current == s) finish("Could not share this clip. Check your connection and the 32 MiB limit.");
				});
			}
		});
	}

	private void hosted(Session s)
	{
		if (s != current) return;
		PartyMedia.Upload upload = s.upload;
		Audience now = members();
		if (!present(s) || now == null || !now.peers.equals(s.guests.keySet()) || !viewer.openParty(upload.clip, s.selection, true))
		{
			finish("Party or replay changed. No invitation sent.");
			return;
		}
		s.clip = upload.clip;
		show(Stage.HOST, "Hosting a party replay. Your timeline leads. Each viewer controls their camera.");
		if (sendClock(s, INVITE)) toast.accept("Replay shared with your party");
		else finish("Could not send the invitation. Check your party connection.");
	}

	/** Guests opt in before sending a request, contacting Embertide or replacing a replay. */
	void watch(View expected, boolean follow)
	{
		Session s = current;
		if (view != expected || s == null || !present(s) || s.hosting()) return;
		if (s.clip != null)
		{
			if (s.follow != follow && viewer.showing(s.clip)) mode(s, follow);
			return;
		}
		if (view.stage != Stage.INVITED) return;
		s.follow = follow;
		s.selection = viewer.selection();
		s.requested = millis.getAsLong();
		s.downloading = false;
		show(Stage.WAITING, "Requesting the replay from the host…");
		network.execute(() ->
		{
			try
			{
				PartyGrant key = new PartyGrant();
				client.execute(() -> {
					if (!present(s) || view.stage != Stage.WAITING) return;
					s.request = key;
					EmbertideReplayMessage ask = new EmbertideReplayMessage(REQUEST, s.id);
					ask.to = s.host;
					ask.key = key.publicKey();
					if (!send(ask)) retry(s);
				});
			}
			catch (Exception e) { client.execute(() -> retry(s)); }
		});
	}

	private void retry(Session s)
	{
		if (current != s || view.stage != Stage.WAITING) return;
		s.request = null;
		s.downloading = false;
		show(Stage.INVITED, "Could not open this replay. Retry while the host is sharing.");
	}

	void receive(EmbertideReplayMessage m)
	{
		if (closed || m.version != VERSION || m.session == null || m.session.length() != 36) return;
		long sender = m.getMemberId();
		long now = millis.getAsLong();
		if (m.op == INVITE)
		{
			if (current != null || now < nextInvite || !m.validClock()) return;
			Audience group = members();
			if (group == null || !group.peers.contains(sender)) return;
			PartyMember member = party.getMemberById(sender);
			if (member == null) return;
			String name = member.getDisplayName();
			if (name == null || !name.matches("[A-Za-z0-9 _\u00a0-]{1,12}")) name = "A party member";
			current = new Session(group, m.session, sender, viewer.selection());
			nextInvite = now + 3000;
			show(Stage.INVITED, name + " shared a replay. Watch alone or follow their timeline. Watching downloads the scene from media.embertide.gg, a service outside RuneLite that receives your IP address.");
			toast.accept("Party replay available in Embertide");
			chat.accept(name + " shared a party replay.", " Open the Embertide panel to watch.");
		}
		Session s = current;
		if (s == null || !s.id.equals(m.session) || !present(s) || sender == s.local) return;
		if (s.hosting())
		{
			Guest guest = s.guests.get(sender);
			if (m.to != s.local || guest == null || party.getMemberById(sender) == null
				|| s.clip == null || !viewer.showing(s.clip)) return;
			if (m.op == REQUEST && m.key != null && m.key.length() <= 80)
			{
				if (now < guest.nextRequest)
				{
					EmbertideReplayMessage wait = new EmbertideReplayMessage(REFUSED, s.id);
					wait.to = sender;
					send(wait);
					return;
				}
				guest.nextRequest = now + 5000;
				grant(s, sender, m.key);
			}
			else if (guest.granted && m.op == FOLLOW)
			{
				if (guest.followUntil <= now) s.syncRequested = true;
				guest.followUntil = now + FOLLOW_TIMEOUT_MS;
			}
			else if (m.op == UNFOLLOW) guest.followUntil = 0;
			return;
		}
		if (sender != s.host) return;
		if (m.op == END)
		{
			s.follow = false;
			finish("The host stopped sharing.");
		}
		else if ((m.op == INVITE || m.op == SYNC) && m.validClock() && m.sequence > s.sequence)
		{
			s.sequence = m.sequence;
			s.lastHeard = now;
			if (s.follow && s.clip != null) synchronise(s, m, now);
		}
		else if (m.to == s.local && view.stage == Stage.WAITING && s.request != null && !s.downloading)
		{
			if (m.op == REFUSED) retry(s);
			else if (m.op == GRANT && m.data != null && m.data.length() <= 4096 && m.key != null && m.key.length() <= 80)
			{
				download(s, m);
			}
		}
	}

	private void grant(Session s, long sender, String peer)
	{
		network.execute(() ->
		{
			if (s.cancelled) return;
			EmbertideReplayMessage reply = new EmbertideReplayMessage(GRANT, s.id);
			reply.to = sender;
			try
			{
				PartyGrant key = new PartyGrant();
				reply.key = key.publicKey();
				reply.data = key.seal(peer, s.context(sender), media.grant(s.upload));
			}
			catch (Exception e) { reply.op = REFUSED; }
			client.execute(() -> {
				Guest guest = s.guests.get(sender);
				if (!present(s) || guest == null || party.getMemberById(sender) == null || !viewer.showing(s.clip)) return;
				if (!send(reply)) finish("Lost the party connection. Sharing stopped.");
				else if (reply.op == GRANT) guest.granted = true;
			});
		});
	}

	private void download(Session s, EmbertideReplayMessage reply)
	{
		PartyGrant request = s.request;
		s.downloading = true;
		show(Stage.WAITING, "Opening the party replay…");
		network.execute(() ->
		{
			if (s.cancelled) return;
			try
			{
				String url = request.open(reply.key, s.context(s.local), reply.data);
				if (s.cancelled) return;
				PartyClip clip = media.download(url);
				client.execute(() -> {
					if (!present(s) || s.request != request || view.stage != Stage.WAITING) return;
					s.request = null;
					if (!viewer.openParty(clip, s.selection, s.follow))
					{
						finish("Replay changed or logged out. Invitation closed.");
						return;
					}
					s.clip = clip;
					mode(s, s.follow);
				});
			}
			catch (Exception e) { client.execute(() -> { if (s.request == request) retry(s); }); }
		});
	}

	private void mode(Session s, boolean follow)
	{
		if (follow)
		{
			// The host may have been silent for minutes. Wait for a fresh clock instead of replaying the invitation.
			if (!signal(s, FOLLOW))
			{
				s.follow = false;
				finish("Could not reach the host.");
				return;
			}
			s.lastHeard = s.lastSent;
		}
		else if (s.follow) signal(s, UNFOLLOW);
		s.follow = follow;
		s.controls = viewer.controls();
		show(follow ? Stage.FOLLOWING : Stage.SOLO, follow
			? "Following the host. Scrub or pause to take control." : "Watching independently. Your camera stays yours.");
	}

	private boolean signal(Session s, int op)
	{
		EmbertideReplayMessage message = new EmbertideReplayMessage(op, s.id);
		message.to = s.host;
		s.lastSent = millis.getAsLong();
		return send(message);
	}

	private void synchronise(Session s, EmbertideReplayMessage m, long now)
	{
		if (s.controls != viewer.controls())
		{
			mode(s, false);
			return;
		}
		long transit = now - m.sent;
		double advance = transit >= 0 && transit < 1500 ? transit / 1000.0 : 0;
		viewer.follow(s.clip, m.seconds + (m.playing ? advance * m.rate : 0), m.rate, m.playing, m.loop);
	}

	private boolean send(EmbertideReplayMessage message)
	{
		try
		{
			party.send(message);
			return true;
		}
		catch (RuntimeException disconnected)
		{
			// The party socket can close between a membership check and a send.
			return false;
		}
	}

	private boolean sendClock(Session s, int op)
	{
		EmbertideReplayMessage m = new EmbertideReplayMessage(op, s.id);
		m.sequence = ++s.sequence;
		m.sent = s.lastSent = millis.getAsLong();
		s.controls = viewer.controls();
		m.seconds = viewer.seconds();
		m.rate = viewer.speed();
		m.loop = viewer.looping();
		m.playing = s.lastPlaying = viewer.playing();
		s.syncRequested = false;
		return send(m);
	}

	private void syncFollowers(Session s, long now)
	{
		long elapsed = now - s.lastSent;
		if (elapsed < MIN_SYNC_MS) return;
		boolean playing = viewer.playing();
		if (!s.syncRequested && s.controls == viewer.controls() && s.lastPlaying == playing
			&& elapsed < (playing ? PLAYING_SYNC_MS : PAUSED_SYNC_MS)) return;
		// One broadcast covers the whole party. Sample the latest controls only when sending.
		for (Guest guest : s.guests.values())
		{
			if (guest.followUntil <= now) continue;
			if (!sendClock(s, SYNC)) finish("Lost the party connection. Sharing stopped.");
			return;
		}
	}

	void tick()
	{
		long now = millis.getAsLong();
		if (closed || now < nextTick) return;
		nextTick = now + 100;
		audience = members();
		Session s = current;
		if (s == null) return;
		if (!present(s) || audience == null || (s.clip != null && !viewer.showing(s.clip)))
		{
			finish("");
			return;
		}
		if (s.hosting())
		{
			s.guests.keySet().retainAll(audience.peers);
			if (s.guests.isEmpty() || (s.clip == null && !s.guests.keySet().equals(audience.peers)))
			{
				finish("The party changed. Sharing stopped.");
				return;
			}
			if (s.clip != null) syncFollowers(s, now);
		}
		else if (view.stage == Stage.WAITING && now - s.requested > 60000) retry(s);
		else if (s.clip != null && s.follow)
		{
			if (s.controls != viewer.controls()) mode(s, false);
			else if (now - s.lastHeard > HOST_TIMEOUT_MS) finish("Lost contact with the host.");
			else if (now - s.lastSent >= RENEW_FOLLOW_MS && !signal(s, FOLLOW)) finish("Could not reach the host.");
		}
	}

	void stop(View expected)
	{
		if (view == expected) finish("");
	}

	void close()
	{
		finish("");
		closed = true;
	}

	private void finish(String notice)
	{
		Session s = current;
		if (s != null) s.cancelled = true;
		if (s != null && !s.hosting() && s.clip != null && s.follow && present(s)) signal(s, UNFOLLOW);
		if (s != null && s.hosting() && s.upload != null)
		{
			network.execute(() -> remove(s));
			if (present(s) && s.clip != null) send(new EmbertideReplayMessage(END, s.id));
		}
		current = null;
		show(notice.isEmpty() ? Stage.IDLE : Stage.NOTICE, notice);
	}

	private void remove(Session s)
	{
		if (!s.removing.compareAndSet(false, true)) return;
		try { media.remove(s.upload); }
		catch (IOException e) { toast.accept("Temporary replay cleanup failed. It expires in 7 days."); }
	}
}
