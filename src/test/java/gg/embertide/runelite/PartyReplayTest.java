package gg.embertide.runelite;

import com.google.gson.Gson;
import gg.embertide.runelite.viewer.PartyClip;
import gg.embertide.runelite.viewer.Viewer;
import java.awt.Component;
import java.awt.Container;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import net.runelite.client.party.PartyMember;
import net.runelite.client.party.PartyService;
import net.runelite.client.util.Filepath;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Before;
import org.junit.Test;
import static gg.embertide.runelite.EmbertideReplayMessage.*;
import static gg.embertide.runelite.PartyReplay.Stage.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class PartyReplayTest
{
	private static final String ID = "00000000-0000-4000-8000-000000000001";
	private static final String URL = "https://media.embertide.gg/embertide-studio/rec/" + ID + "/" + ID
		+ ".mccr.gz?Expires=2000000000&Signature=fixture&Key-Pair-Id=test";
	private final Gson wire = new Gson();
	private final List<PartyMember> members = new ArrayList<>();
	private final Filepath file = mock(Filepath.class);
	private long now = 100000;
	private int grants, downloads, removals;
	private byte[] archive;
	private boolean corrupt;
	private PartyMedia media;
	private Peer host, guest;

	private static PartyMember member(long id)
	{
		PartyMember member = mock(PartyMember.class);
		when(member.getMemberId()).thenReturn(id);
		when(member.getDisplayName()).thenReturn("User " + id);
		return member;
	}

	private final class Peer
	{
		final PartyService service = mock(PartyService.class);
		final Viewer viewer = mock(Viewer.class);
		final Queue<EmbertideReplayMessage> out = new ArrayDeque<>();
		final List<String> chat = new ArrayList<>();
		final PartyReplay replay;

		Peer(long id, Executor network)
		{
			PartyMember me = member(id);
			members.add(me);
			when(service.getMembers()).thenReturn(members);
			when(service.getLocalMember()).thenReturn(me);
			when(service.isInParty()).thenReturn(true);
			when(service.getPartyId()).thenReturn(100L);
			when(service.getMemberById(anyLong())).thenAnswer(c -> members.stream()
				.filter(member -> member.getMemberId() == (long) c.getArgument(0)).findFirst().orElse(null));
			when(viewer.openParty(any(), anyLong(), anyBoolean())).thenReturn(true);
			when(viewer.showing(any())).thenReturn(true);
			when(viewer.speed()).thenReturn(1.0);
			doAnswer(c -> {
				EmbertideReplayMessage outgoing = c.getArgument(0);
				String json = wire.toJson(outgoing);
				assertFalse(json.contains("https:"));
				assertFalse(json.contains("preview_token"));
				assertFalse(json.contains("owner_key"));
				EmbertideReplayMessage packet = wire.fromJson(json, EmbertideReplayMessage.class);
				packet.setMemberId(id);
				out.add(packet);
				return null;
			}).when(service).send(any(EmbertideReplayMessage.class));
			replay = new PartyReplay(service, viewer, media, network, Runnable::run, ignored -> { },
				(highlight, rest) -> chat.add(highlight + rest), () -> now);
		}

		void share()
		{
			replay.tick();
			replay.share(replay.audience(), file);
		}

		void accept(boolean together)
		{
			replay.watch(replay.view(), together);
		}
	}

	private ClipShare.Answer api(String method, String url, java.util.Map<String, String> headers, byte[] body)
	{
		if (method.equals("PUT"))
		{
			archive = body;
			return new ClipShare.Answer(200, "");
		}
		String answer;
		if (url.endsWith("/devices")) answer = "{'device_token':'fixture'}";
		else if (url.endsWith("/uploads"))
		{
			String json = new String(body, StandardCharsets.UTF_8);
			assertTrue(json.contains("preview_token_hash"));
			assertTrue(json.contains("owner_key_hash"));
			assertTrue(json.contains("party.e4d"));
			answer = "{'upload_id':'fixture','recording_id':'" + ID + "'}";
		}
		else if (url.endsWith("/parts")) answer = "{'url':'https://embertide-media.s3.us-east-1.amazonaws.com/part'}";
		else if (url.endsWith("/complete")) answer = "{}";
		else if (url.endsWith("/read"))
		{
			grants++;
			answer = "{'url':'" + URL + "','recording_id':'" + ID + "','part':'archive','expires_in':60}";
		}
		else if (url.endsWith("/remove"))
		{
			removals++;
			answer = "{}";
		}
		else throw new AssertionError("Unexpected operation");
		return new ClipShare.Answer(200, answer.replace('\'', '"'));
	}

	@Before
	public void setUp() throws Exception
	{
		String input = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs','secret':'omit'}\n"
			+ "{'type':'presence','user_id':'player','payload':{'present_players':['omit']}}\n"
			+ "{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,0,-1,-1,0,0,7]]}}\n"
			+ "{'type':'osrs.inventory','payload':{'items':['omit']}}\n"
			+ "{'type':'osrs.chatbox','payload':{'text':'omit'}}\n"
			+ "{'type':'future.private.data','elapsed_s':15,'payload':{'text':'omit'}}\n";
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (GZIPOutputStream zip = new GZIPOutputStream(bytes))
		{
			zip.write(input.replace('\'', '"').getBytes(StandardCharsets.UTF_8));
		}
		when(file.isFile()).thenReturn(true);
		when(file.openInputStream()).thenAnswer(c -> new ByteArrayInputStream(bytes.toByteArray()));
		OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain -> {
			downloads++;
			assertEquals(TimeUnit.SECONDS.toNanos(45), chain.call().timeout().timeoutNanos());
			assertTrue(URL.equals(chain.request().url().toString()));
			byte[] copy = archive.clone();
			if (corrupt) copy[copy.length - 1] ^= 1;
			return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("OK")
				.code(200).body(ResponseBody.create(null, copy)).build();
		}).build();
		media = new PartyMedia(wire, new ClipShare(this::api, wire), new ClipHttp(http));
		host = new Peer(1, Runnable::run);
		guest = new Peer(2, Runnable::run);
	}

	private void invite()
	{
		host.share();
		assertEquals(HOST, host.replay.view().stage);
		guest.replay.receive(host.out.remove());
		assertEquals(INVITED, guest.replay.view().stage);
		assertEquals(0, grants);
		assertEquals(0, downloads);
	}

	private void join(boolean follow)
	{
		invite();
		open(guest, follow);
	}

	private void open(Peer peer, boolean follow)
	{
		peer.accept(follow);
		host.replay.receive(peer.out.remove());
		peer.replay.receive(host.out.remove());
	}

	private void signal(Peer peer, int op)
	{
		EmbertideReplayMessage packet = peer.out.remove();
		assertEquals(op, packet.op);
		assertEquals(1L, packet.to);
		host.replay.receive(packet);
	}

	private EmbertideReplayMessage clockAfter(long delay)
	{
		now += delay;
		host.replay.tick();
		EmbertideReplayMessage packet = host.out.remove();
		assertEquals(SYNC, packet.op);
		assertTrue(host.out.isEmpty());
		return packet;
	}

	@Test
	public void onlyTheGuestGetsOneChatNoticeForTheInvitation()
	{
		host.share();
		EmbertideReplayMessage invitation = host.out.remove();
		host.replay.receive(invitation);
		guest.replay.receive(invitation);
		guest.replay.receive(invitation);
		now += 60000;
		host.replay.tick();
		guest.replay.tick();
		assertEquals(INVITED, guest.replay.view().stage);
		assertTrue(host.out.isEmpty());
		guest.replay.receive(invitation);
		assertTrue(host.chat.isEmpty());
		assertEquals(List.of("User 1 shared a party replay. Open the Embertide panel to watch."), guest.chat);
		assertTrue(guest.out.isEmpty());
	}

	@Test
	public void chatIgnoresOutsidersAndUsesASafeDisplayName()
	{
		host.share();
		EmbertideReplayMessage invitation = host.out.remove();
		invitation.setMemberId(99L);
		guest.replay.receive(invitation);
		assertTrue(guest.chat.isEmpty());
		when(members.get(0).getDisplayName()).thenReturn("<img=1>");
		invitation.setMemberId(1L);
		guest.replay.receive(invitation);
		assertEquals(List.of("A party member shared a party replay. Open the Embertide panel to watch."), guest.chat);
	}

	@Test
	public void twoPeersOptInAndSynchroniseOnlyTheTimeline() throws Exception
	{
		join(true);
		assertEquals(FOLLOWING, guest.replay.view().stage);
		signal(guest, FOLLOW);
		guest.replay.receive(clockAfter(200));
		assertEquals(1, downloads);
		try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(archive)))
		{
			String rows = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			assertFalse(rows.contains("omit"));
			assertTrue(rows.contains("osrs.poses"));
			assertTrue(rows.contains("15.0"));
		}
		when(host.viewer.controls()).thenReturn(1L);
		when(host.viewer.seconds()).thenReturn(5.0);
		when(host.viewer.playing()).thenReturn(true);
		when(host.viewer.speed()).thenReturn(2.0);
		when(host.viewer.looping()).thenReturn(true);
		EmbertideReplayMessage sync = clockAfter(200);
		now += 100;
		guest.replay.receive(sync);
		verify(guest.viewer).follow(any(), eq(5.2), eq(2.0), eq(true), eq(true));
		guest.replay.receive(sync);
		verify(guest.viewer, times(2)).follow(any(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean());
		when(guest.viewer.controls()).thenReturn(1L);
		guest.replay.tick();
		assertEquals(SOLO, guest.replay.view().stage);
		signal(guest, UNFOLLOW);
		guest.accept(true);
		assertEquals(FOLLOWING, guest.replay.view().stage);
		signal(guest, FOLLOW);
		host.replay.stop(host.replay.view());
		guest.replay.receive(host.out.remove());
		assertTrue(guest.out.isEmpty());
		assertEquals(1, removals);
		assertEquals(NOTICE, guest.replay.view().stage);
	}

	@Test
	public void partyClocksAcceptOnlyOfferedRatesAndAccountForSlowMotionInTransit()
	{
		join(true);
		signal(guest, FOLLOW);
		when(host.viewer.playing()).thenReturn(true);
		when(host.viewer.speed()).thenReturn(.1);
		when(host.viewer.seconds()).thenReturn(3.0);
		EmbertideReplayMessage sync = clockAfter(200);
		now += 100;
		guest.replay.receive(sync);
		verify(guest.viewer).follow(any(), eq(3.01), eq(.1), eq(true), anyBoolean());
		for (double rate : new double[]{.01, .11, 0, -1, 5, Double.NaN, Double.POSITIVE_INFINITY})
		{
			sync.rate = rate;
			assertFalse(sync.validClock());
		}
	}

	@Test
	public void independentPlaybackStaysQuietAndRejoinsAtTheCurrentPosition()
	{
		join(false);
		when(host.viewer.seconds()).thenReturn(12.0);
		when(host.viewer.controls()).thenReturn(1L);
		now += 60000;
		host.replay.tick();
		guest.replay.tick();
		assertEquals(SOLO, guest.replay.view().stage);
		assertTrue(host.out.isEmpty());
		assertTrue(guest.out.isEmpty());
		guest.accept(true);
		signal(guest, FOLLOW);
		EmbertideReplayMessage packet = clockAfter(100);
		packet.setMemberId(3L);
		guest.replay.receive(packet);
		verify(guest.viewer, never()).follow(any(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean());
		packet.setMemberId(1L);
		guest.replay.receive(packet);
		verify(guest.viewer).follow(any(), eq(12.0), eq(1.0), eq(false), eq(false));
		packet.setMemberId(3L);
		packet.op = END;
		guest.replay.receive(packet);
		assertEquals(FOLLOWING, guest.replay.view().stage);
		now += 16000;
		guest.replay.tick();
		assertEquals(NOTICE, guest.replay.view().stage);
	}

	@Test
	public void rapidScrubbingSendsFiveClocksPerSecondAndIncludesTheFinalPosition()
	{
		join(true);
		signal(guest, FOLLOW);
		guest.replay.receive(clockAfter(200));
		for (int i = 1; i <= 11; ++i)
		{
			when(host.viewer.controls()).thenReturn((long) i);
			when(host.viewer.seconds()).thenReturn(i / 2.0);
			now += 100;
			host.replay.tick();
			assertEquals(i / 2, host.out.size());
		}
		for (int i = 1; i <= 5; ++i)
		{
			EmbertideReplayMessage clock = host.out.remove();
			assertEquals(SYNC, clock.op);
			assertEquals(i, clock.seconds, 0.0);
		}
		guest.replay.receive(clockAfter(100));
		verify(guest.viewer).follow(any(), eq(5.5), eq(1.0), eq(false), eq(false));
	}

	@Test
	public void pausedFollowersGetTenClocksPerMinuteAndPlayingFollowersGetThirty()
	{
		join(true);
		signal(guest, FOLLOW);
		guest.replay.receive(clockAfter(200));
		for (boolean playing : List.of(false, true))
		{
			if (playing)
			{
				when(host.viewer.playing()).thenReturn(true);
				EmbertideReplayMessage resumed = clockAfter(200);
				assertTrue(resumed.playing);
				guest.replay.receive(resumed);
			}
			int clocks = 0;
			for (int i = 1; i <= 60; i++)
			{
				now += 1000;
				host.replay.tick();
				while (!host.out.isEmpty())
				{
					EmbertideReplayMessage packet = host.out.remove();
					assertEquals(SYNC, packet.op);
					assertEquals(playing, packet.playing);
					guest.replay.receive(packet);
					clocks++;
				}
				guest.replay.tick();
				assertEquals(FOLLOWING, guest.replay.view().stage);
				if (!guest.out.isEmpty()) signal(guest, FOLLOW);
			}
			assertEquals(playing ? 30 : 10, clocks);
		}
		when(host.viewer.playing()).thenReturn(false);
		assertFalse(clockAfter(200).playing);
	}

	@Test
	public void oneClockServesBothFollowersUntilTheLastOneLeaves()
	{
		Peer other = new Peer(3, Runnable::run);
		host.share();
		EmbertideReplayMessage invitation = host.out.remove();
		guest.replay.receive(invitation);
		other.replay.receive(invitation);
		open(guest, true);
		open(other, true);
		signal(guest, FOLLOW);
		signal(other, FOLLOW);
		EmbertideReplayMessage clock = clockAfter(200);
		guest.replay.receive(clock);
		other.replay.receive(clock);
		guest.accept(false);
		signal(guest, UNFOLLOW);
		clock = clockAfter(6000);
		guest.replay.receive(clock);
		other.replay.receive(clock);
		verify(guest.viewer).follow(any(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean());
		verify(other.viewer, times(2)).follow(any(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean());
		other.replay.stop(other.replay.view());
		signal(other, UNFOLLOW);
		when(host.viewer.controls()).thenReturn(1L);
		now += 6000;
		host.replay.tick();
		assertTrue(host.out.isEmpty());
		assertEquals(HOST, host.replay.view().stage);
	}

	@Test
	public void lastFollowerLeavingThePartySilencesSyncButKeepsSoloViewingAvailable()
	{
		Peer other = new Peer(3, Runnable::run);
		host.share();
		EmbertideReplayMessage invitation = host.out.remove();
		guest.replay.receive(invitation);
		other.replay.receive(invitation);
		open(guest, true);
		open(other, false);
		signal(guest, FOLLOW);
		EmbertideReplayMessage first = clockAfter(200);
		other.replay.receive(first);
		members.remove(guest.service.getLocalMember());
		when(host.viewer.playing()).thenReturn(true);
		when(host.viewer.seconds()).thenReturn(9.0);
		now += 20000;
		host.replay.tick();
		other.replay.tick();
		assertEquals(HOST, host.replay.view().stage);
		assertEquals(SOLO, other.replay.view().stage);
		assertTrue(host.out.isEmpty());
		assertEquals(0, removals);
		other.accept(true);
		signal(other, FOLLOW);
		other.replay.receive(clockAfter(100));
		verify(other.viewer).follow(any(), eq(9.0), eq(1.0), eq(true), eq(false));
	}

	@Test
	public void aLostUnfollowDoesNotKeepTheHostBroadcasting()
	{
		join(true);
		signal(guest, FOLLOW);
		guest.replay.receive(clockAfter(200));
		when(guest.viewer.showing(any())).thenReturn(false);
		guest.replay.tick();
		assertEquals(UNFOLLOW, guest.out.remove().op);
		now += 90000;
		host.replay.tick();
		assertTrue(host.out.isEmpty());
	}

	@Test
	public void slowDownloadsDoNotStartSyncOrTimeOutWhileTheHostIsSilent()
	{
		Queue<Runnable> tasks = new ArrayDeque<>();
		Peer other = new Peer(3, tasks::add);
		host.share();
		other.replay.receive(host.out.remove());
		other.accept(true);
		tasks.remove().run();
		host.replay.receive(other.out.remove());
		other.replay.receive(host.out.remove());
		now += 20000;
		host.replay.tick();
		other.replay.tick();
		assertEquals(WAITING, other.replay.view().stage);
		assertTrue(host.out.isEmpty());
		assertTrue(other.out.isEmpty());
		tasks.remove().run();
		signal(other, FOLLOW);
		other.replay.receive(clockAfter(100));
		assertEquals(FOLLOWING, other.replay.view().stage);
	}

	@Test
	public void unapprovedGuestsCannotStartTheClock()
	{
		host.share();
		EmbertideReplayMessage invitation = host.out.remove();
		EmbertideReplayMessage fake = new EmbertideReplayMessage(FOLLOW, invitation.session);
		fake.to = 1;
		fake.setMemberId(2L);
		host.replay.receive(fake);
		members.add(member(3L));
		fake.setMemberId(3L);
		host.replay.receive(fake);
		now += 6000;
		host.replay.tick();
		assertTrue(host.out.isEmpty());
	}

	@Test
	public void lateJoinersAndDepartedMembersCannotRequestGrants()
	{
		invite();
		guest.accept(true);
		EmbertideReplayMessage request = guest.out.remove();
		members.add(member(3L));
		request.setMemberId(3L);
		host.replay.receive(request);
		members.remove(1);
		request.setMemberId(2L);
		host.replay.receive(request);
		assertEquals(0, grants);
		now += 150;
		host.replay.tick();
		assertEquals(1, removals);
	}

	@Test
	public void alteredDownloadCannotReplaceTheViewer()
	{
		corrupt = true;
		join(true);
		assertEquals(INVITED, guest.replay.view().stage);
		verify(guest.viewer, never()).openParty(any(), anyLong(), anyBoolean());
	}

	@Test
	public void disconnectedPartyCannotStrandTheUpload()
	{
		doThrow(new IllegalStateException()).when(host.service).send(any(EmbertideReplayMessage.class));
		host.share();
		assertEquals(NOTICE, host.replay.view().stage);
		assertEquals(1, removals);
		host.replay.close();
		assertEquals(1, removals);
	}

	@Test
	public void retryDuringCooldownReturnsToTheInvitation()
	{
		corrupt = true;
		join(true);
		corrupt = false;
		guest.accept(false);
		host.replay.receive(guest.out.remove());
		guest.replay.receive(host.out.remove());
		assertEquals(INVITED, guest.replay.view().stage);
		assertEquals(1, grants);
		now += 5000;
		guest.accept(false);
		host.replay.receive(guest.out.remove());
		guest.replay.receive(host.out.remove());
		assertEquals(SOLO, guest.replay.view().stage);
		assertEquals(2, grants);
		assertEquals(1, guest.chat.size());
	}

	@Test
	public void cancelledUploadDoesNotStartOrInvite()
	{
		Queue<Runnable> tasks = new ArrayDeque<>();
		Peer other = new Peer(3, tasks::add);
		other.share();
		other.replay.stop(other.replay.view());
		while (!tasks.isEmpty()) tasks.remove().run();
		assertNull(archive);
		assertTrue(other.out.isEmpty());
	}

	@Test
	public void cancelledDownloadDoesNotReplaceTheViewer()
	{
		Queue<Runnable> tasks = new ArrayDeque<>();
		Peer other = new Peer(3, tasks::add);
		host.share();
		other.replay.receive(host.out.remove());
		other.accept(true);
		tasks.remove().run();
		host.replay.receive(other.out.remove());
		other.replay.receive(host.out.remove());
		other.replay.stop(other.replay.view());
		while (!tasks.isEmpty()) tasks.remove().run();
		assertEquals(0, downloads);
		verify(other.viewer, never()).openParty(any(), anyLong(), anyBoolean());
	}

	@Test
	public void leavingDuringApprovalCannotReceiveTheGrant()
	{
		Queue<Runnable> tasks = new ArrayDeque<>();
		Peer other = new Peer(3, tasks::add);
		other.share();
		tasks.remove().run();
		guest.replay.receive(other.out.remove());
		guest.accept(false);
		other.replay.receive(guest.out.remove());
		members.remove(1);
		tasks.remove().run();
		assertTrue(other.out.isEmpty());
	}

	@Test
	public void rosterChangeBeforeConfirmationDoesNotUpload()
	{
		host.replay.tick();
		members.add(member(3));
		host.replay.share(host.replay.audience(), file);
		assertNull(archive);
		assertEquals(NOTICE, host.replay.view().stage);
	}

	@Test
	public void aGrantIsBoundToOneGuestAndOneSession() throws Exception
	{
		PartyGrant sender = new PartyGrant(), recipient = new PartyGrant(), stranger = new PartyGrant();
		String envelope = sender.seal(recipient.publicKey(), "session", "test");
		assertEquals("test", recipient.open(sender.publicKey(), "session", envelope));
		assertThrows(GeneralSecurityException.class, () -> stranger.open(sender.publicKey(), "session", envelope));
		assertThrows(GeneralSecurityException.class, () -> recipient.open(sender.publicKey(), "other", envelope));
	}

	@Test
	public void onlyFinishedSessionPartsCanBeInvited() throws Exception
	{
		host.replay.tick();
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("Recording", "", "active.partial",
			List.of(new EmbertidePlugin.SavedFile("finished.e4d", 120)), true, true, false);
		when(plugin.panelState()).thenReturn(state);
		when(plugin.partyReplay()).thenReturn(host.replay);
		when(plugin.viewer()).thenReturn(host.viewer);
		when(host.viewer.panel()).thenAnswer(c -> new JPanel());
		SwingUtilities.invokeAndWait(() -> {
			EmbertidePanel panel = new EmbertidePanel(plugin);
			assertNull(find(panel, "Share with party"));
			((JButton) find(panel, "More actions")).doClick(0);
			((JButton) find(panel, "Share with party")).doClick(0);
			((JButton) find(panel, "Send invitation")).doClick();
			verify(plugin).shareParty(host.replay.audience(), "finished.e4d");
			verify(plugin, never()).shareParty(any(), eq("active.partial"));
			panel.dispose();
		});
	}

	@Test
	public void sidePanelRequiresConfirmationAndOffersBothViewingModes() throws Exception
	{
		host.replay.tick();
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("Ready", "", "", List.of(), false, true, false);
		state.clips = List.of(new EmbertidePlugin.SavedFile("clip.e4d", 15, "Test clip"));
		when(plugin.panelState()).thenReturn(state);
		when(plugin.linkState("clip.e4d")).thenReturn(ClipLinks.State.NONE);
		when(plugin.partyReplay()).thenReturn(host.replay);
		when(plugin.viewer()).thenReturn(host.viewer);
		when(host.viewer.panel()).thenAnswer(c -> new JPanel());
		SwingUtilities.invokeAndWait(() -> {
			EmbertidePanel panel = new EmbertidePanel(plugin);
			assertNull(find(panel, "Share with party"));
			((JButton) find(panel, "More actions")).doClick(0);
			((JButton) find(panel, "Share with party")).doClick(0);
			verify(plugin, never()).shareParty(any(), anyString());
			assertNotNull(find(panel, "What does my party see?"));
			JButton send = (JButton) find(panel, "Send invitation");
			assertNotNull(send);
			send.doClick();
			verify(plugin).shareParty(host.replay.audience(), "clip.e4d");
			panel.dispose();
		});
		invite();
		when(plugin.partyReplay()).thenReturn(guest.replay);
		SwingUtilities.invokeAndWait(() -> {
			EmbertidePanel panel = new EmbertidePanel(plugin);
			assertNotNull(find(panel, "Watch replay"));
			JButton together = (JButton) find(panel, "Watch together");
			assertNotNull(together);
			together.doClick();
			verify(plugin).partyAction(guest.replay.view(), true);
			panel.dispose();
		});
	}

	private static Component find(Container parent, String label)
	{
		for (Component child : parent.getComponents())
		{
			if (child instanceof JButton && label.equals(child.getAccessibleContext().getAccessibleName())) return child;
			if (child instanceof JLabel && ((JLabel) child).getText() != null && ((JLabel) child).getText().contains(label)) return child;
			if (child instanceof Container)
			{
				Component found = find((Container) child, label);
				if (found != null) return found;
			}
		}
		return null;
	}

	@Test
	public void grantCannotSelectAnotherOriginOrAnOversizeDownload()
	{
		for (String bad : List.of(URL.replace("https:", "http:"), URL.replace("media.", "other."),
			URL.replace("/rec/", "/elsewhere/"), URL + "#fragment", "https://media.embertide.gg@localhost/"))
		{
			assertThrows(IOException.class, () -> PartyMedia.archive(bad));
		}
		assertThrows(IOException.class, () -> media.download("99999999\n" + "1".repeat(64) + "\n" + URL));
		assertEquals(0, downloads);
	}
}
