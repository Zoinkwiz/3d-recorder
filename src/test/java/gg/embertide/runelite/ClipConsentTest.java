package gg.embertide.runelite;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.gson.Gson;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.ScheduledExecutorService;
import java.util.zip.GZIPOutputStream;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

/** Keep local file checks and queued HTTP work separate. Link checks use a fake server. */
@RunWith(MockitoJUnitRunner.class)
public class ClipConsentTest
{
	private static final String FILE = "clip.e4d";
	private static final String TITLE = "Boss";
	@Mock private EmbertideConfig config;
	@Mock private Filepath folder;
	@Mock private ScheduledExecutorService executor;
	@Mock private ScheduledExecutorService network;
	@InjectMocks private EmbertidePlugin plugin;

	@Before
	public void start() throws Exception
	{
		set("enabled", true);
		set("gson", new Gson());
		set("savedClips", java.util.List.of(new EmbertidePlugin.SavedFile(FILE, 1, TITLE).at(folder)));
	}

	private void set(String field, Object value) throws Exception
	{
		Field f = EmbertidePlugin.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(plugin, value);
	}

	private void inspect(String type) throws IOException
	{
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		try (GZIPOutputStream zip = new GZIPOutputStream(file))
		{
			zip.write(("{\"type\":\"" + type + "\"}\n").getBytes(UTF_8));
		}
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(file.toByteArray()));
		runCheck();
	}

	private void runCheck()
	{
		assertEquals(ClipLinks.Kind.CHECKING, plugin.linkState(FILE).kind);
		verifyNoInteractions(network);
		ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
		verify(executor).execute(task.capture());
		task.getValue().run();
	}

	@Test
	public void staleLinkNeverTriggersAnUploadFromTheHotkeyOrAutomaticSharing() throws Exception
	{
		String url = ClipShare.SITE + "/watch/?share=" + "v".repeat(43);
		ClipLinks links = new ClipLinks();
		links.ready(new ClipLinks.Kept(FILE, TITLE, 10, url, ClipShare.PERMANENT, "example", null));
		set("links", links);
		set("clipShare", new ClipShare((method, to, headers, body) ->
		{
			assertEquals("GET", method);
			return new ClipShare.Answer(404, "{\"error\":\"share_not_found\"}");
		}, new Gson()));
		plugin.shareClip(FILE, TITLE, false);
		assertEquals(ClipLinks.Kind.VERIFYING, plugin.linkState(FILE).kind);
		ArgumentCaptor<Runnable> check = ArgumentCaptor.forClass(Runnable.class);
		verify(network).execute(check.capture());
		check.getValue().run();
		plugin.shareClip(FILE, TITLE, false);
		plugin.shareClip(FILE, TITLE, true);
		assertEquals(ClipLinks.Kind.UNAVAILABLE, plugin.linkState(FILE).kind);
		verifyNoInteractions(executor);
		verify(network).execute(any(Runnable.class));
		plugin.shareClip(FILE, TITLE);
		assertEquals(ClipLinks.Kind.CHECKING, plugin.linkState(FILE).kind);
		verify(executor).execute(any(Runnable.class));
	}

	@Test
	public void firstUploadCanBeCancelledWithoutConsentOrNetworkWork() throws IOException
	{
		plugin.shareClip(FILE, TITLE);
		plugin.shareClip(FILE, TITLE);
		inspect(RowTypes.POSITION);
		assertEquals(ClipLinks.Screen.OMIT, plugin.linkState(FILE).screen);
		plugin.answerLink(FILE, TITLE, null, false, false);
		assertEquals(ClipLinks.Kind.NONE, plugin.linkState(FILE).kind);
		verify(config, never()).setClipShareAgreed(anyBoolean());
		verifyNoInteractions(network);
	}

	@Test
	public void rememberingTheInterfaceChoiceKeepsUploadConfirmationOn() throws IOException
	{
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipShareAlwaysAsk()).thenReturn(true);
		when(config.clipShareAsk()).thenReturn(true);
		plugin.shareClip(FILE, TITLE);
		inspect("osrs.click");
		assertEquals(ClipLinks.Screen.ASK, plugin.linkState(FILE).screen);
		verifyNoInteractions(network);
		plugin.answerLink(FILE, TITLE, false, true, false);
		plugin.answerLink(FILE, TITLE, true, true, false);
		verify(config).setClipShareAgreed(true);
		verify(config).setClipShareAsk(false);
		verify(config).setClipShareScreen(false);
		assertEquals(ClipLinks.Kind.UPLOADING, plugin.linkState(FILE).kind);
		verify(network).execute(any(Runnable.class));
	}

	@Test
	public void automaticUploadsWaitEvenWithASavedInterfaceChoice() throws IOException
	{
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipShareAlwaysAsk()).thenReturn(true);
		when(config.clipShareScreen()).thenReturn(true);
		plugin.shareClip(FILE, TITLE, true);
		inspect("osrs.inventory");
		assertEquals(ClipLinks.Screen.INCLUDE, plugin.linkState(FILE).screen);
		verifyNoInteractions(network);
	}

	@Test
	public void alwaysAskCoversClipsWithoutAnInterfaceAfterPriorConsent() throws IOException
	{
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipShareAlwaysAsk()).thenReturn(true);
		plugin.shareClip(FILE, TITLE);
		inspect(RowTypes.POSITION);
		assertEquals(ClipLinks.Screen.OMIT, plugin.linkState(FILE).screen);
		verifyNoInteractions(network);
	}

	@Test
	public void manualUploadWithPriorConsentStillAsksAboutRecordedScreens() throws IOException
	{
		when(config.clipShareAgreed()).thenReturn(true);
		when(config.clipShareAsk()).thenReturn(true);
		plugin.shareClip(FILE, TITLE);
		inspect("osrs.widgets");
		assertEquals(ClipLinks.Screen.ASK, plugin.linkState(FILE).screen);
		verifyNoInteractions(network);
	}

	@Test
	public void priorConsentAllowsAutomaticUploadsByDefault() throws IOException
	{
		when(config.clipShareAgreed()).thenReturn(true);
		plugin.shareClip(FILE, TITLE, true);
		inspect("osrs.inventory");
		assertEquals(ClipLinks.Kind.UPLOADING, plugin.linkState(FILE).kind);
		verify(network).execute(any(Runnable.class));
	}

	@Test
	public void manualUploadAlwaysOffersVoiceForThisClipEvenAfterPriorConsent() throws IOException
	{
		when(config.clipShareAgreed()).thenReturn(true);
		plugin.shareClip(FILE, TITLE);
		inspect(RowTypes.MICROPHONE);
		assertEquals(ClipLinks.Screen.OMIT, plugin.linkState(FILE).screen);
		assertTrue(plugin.linkState(FILE).hasMicrophone);
		verifyNoInteractions(network);
	}

	@Test
	public void unattendedVoiceClipUploadsWithoutAnOptInPrompt() throws IOException
	{
		when(config.clipShareAgreed()).thenReturn(true);
		plugin.shareClip(FILE, TITLE, true);
		inspect(RowTypes.MICROPHONE);
		assertEquals(ClipLinks.Kind.UPLOADING, plugin.linkState(FILE).kind);
		verify(network).execute(any(Runnable.class));
	}

	@Test
	public void unreadableClipFailsLocally() throws IOException
	{
		when(folder.openInputStream()).thenThrow(new IOException("File unavailable"));
		plugin.shareClip(FILE, TITLE);
		runCheck();
		assertEquals(ClipLinks.Kind.FAILED, plugin.linkState(FILE).kind);
		verifyNoInteractions(network);
	}
}
