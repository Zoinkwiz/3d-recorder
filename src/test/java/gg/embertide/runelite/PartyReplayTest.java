package gg.embertide.runelite;

import com.google.gson.Gson;
import gg.embertide.runelite.viewer.PartyClip;
import gg.embertide.runelite.viewer.Viewer;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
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
			replay = new PartyReplay(service, viewer, media, network, Runnable::run, ignored -> { }, () -> now);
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
		else if (url.endsWith("/parts")) answer = "{'url':'upload-part'}";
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
			assertTrue(URL.equals(chain.request().url().toString()));
			byte[] copy = archive.clone();
			if (corrupt) copy[copy.length - 1] ^= 1;
			return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("OK")
				.code(200).body(ResponseBody.create(null, copy)).build();
		}).build();
		media = new PartyMedia(new ClipShare(this::api, new Gson()), http);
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
		guest.accept(follow);
		host.replay.receive(guest.out.remove());
		guest.replay.receive(host.out.remove());
	}

	@Test
	public void twoPeersOptInAndSynchroniseOnlyTheTimeline() throws Exception
	{
		join(true);
		assertEquals(FOLLOWING, guest.replay.view().stage);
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
		now += 120;
		host.replay.tick();
		EmbertideReplayMessage sync = host.out.remove();
		now += 100;
		guest.replay.receive(sync);
		verify(guest.viewer).follow(any(), eq(5.2), eq(2.0), eq(true), eq(true));
		guest.replay.receive(sync);
		verify(guest.viewer, times(2)).follow(any(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean());
		when(guest.viewer.controls()).thenReturn(1L);
		guest.replay.tick();
		assertEquals(SOLO, guest.replay.view().stage);
		guest.accept(true);
		assertEquals(FOLLOWING, guest.replay.view().stage);
		host.replay.stop(host.replay.view());
		guest.replay.receive(host.out.remove());
		assertEquals(1, removals);
		assertEquals(NOTICE, guest.replay.view().stage);
	}

	@Test
	public void independentPlaybackIgnoresClockAndOtherSenders()
	{
		join(false);
		assertEquals(SOLO, guest.replay.view().stage);
		now += 2010;
		host.replay.tick();
		EmbertideReplayMessage packet = host.out.remove();
		guest.replay.receive(packet);
		verify(guest.viewer, never()).follow(any(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean());
		packet.setMemberId(3L);
		packet.op = END;
		guest.replay.receive(packet);
		assertEquals(SOLO, guest.replay.view().stage);
		guest.accept(true);
		verify(guest.viewer).follow(any(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean());
		now += 16000;
		guest.replay.tick();
		assertEquals(NOTICE, guest.replay.view().stage);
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
			Component action = find(panel, "Share with party");
			assertNotNull(action);
			action.dispatchEvent(new MouseEvent(action, MouseEvent.MOUSE_CLICKED, 0, 0, 2, 2, 1, false));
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
			Component action = find(panel, "Share with party");
			assertNotNull(action);
			action.dispatchEvent(new MouseEvent(action, MouseEvent.MOUSE_CLICKED, 0, 0, 2, 2, 1, false));
			verify(plugin, never()).shareParty(any(), anyString());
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
			if (child instanceof JButton && label.equals(((JButton) child).getText())) return child;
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
