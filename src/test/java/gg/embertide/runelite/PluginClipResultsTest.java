package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.util.Filepath;
import org.junit.Test;

public class PluginClipResultsTest
{
	private final List<PluginMessage> replies = new ArrayList<>();
	private boolean allowed = true;
	private boolean files;
	private long now;
	private final PluginClipResults results = results(Runnable::run);
	private final ClipShare.Link link = new ClipShare.Link("https://embertide.gg/replay/example", 1234, "remote", "private");

	private PluginClipResults results(Executor client)
	{
		return new PluginClipResults(client, () -> allowed, () -> files, () -> true, () -> now, replies::add);
	}

	private void save(Object id, String file)
	{
		ClipTriggers.Trigger trigger = new ClipTriggers.Trigger("plugin", "Title");
		results.listen(trigger, id, false);
		results.saved(trigger, file, "local", null);
	}

	@Test
	public void onlyTheFirstSuccessfulUploadReturnsTheViewerLink()
	{
		save("other", "other.e4d");
		save("dink:1", "clip.e4d");
		results.uploadStopped("clip.e4d", false);
		results.uploaded("clip.e4d", link);
		results.uploaded("clip.e4d", link);
		results.uploaded("unrelated.e4d", link);
		assertEquals(4, replies.size());
		assertEquals(Map.of("requestId", "dink:1", "clipId", "local", "status", "uploadFailed"), replies.get(2).getData());
		assertEquals(new PluginMessage("3d-recorder", "clipResult", Map.of("requestId", "dink:1", "clipId", "local",
			"status", "uploaded", "recordingId", "remote", "url", link.url, "expiresAt", 1234L)), replies.get(3));
	}

	@Test
	public void invalidIdsAndDisabledRepliesNeverSubscribeToLaterUploads()
	{
		for (Object invalid : List.of(1, "", "a".repeat(65), "<hello>", "two lines\n", "../file"))
		{
			save(invalid, "clip.e4d");
		}
		save(null, "clip.e4d");
		allowed = false;
		save("id", "clip.e4d");
		allowed = true;
		results.uploaded("clip.e4d", link);
		assertTrue(replies.isEmpty());
	}

	@Test
	public void revocationInvalidatesQueuedRepliesAndOutstandingSaves()
	{
		List<Runnable> queue = new ArrayList<>();
		PluginClipResults queued = results(queue::add);
		ClipTriggers.Trigger trigger = new ClipTriggers.Trigger("plugin", "Title");
		queued.listen(trigger, "id", false);
		queued.saved(trigger, "clip.e4d", "local", null);
		queued.uploaded("clip.e4d", link);
		assertEquals(2, queue.size());
		queued.clear();
		queued.saved(trigger, "other.e4d", "local", null);
		queue.forEach(Runnable::run);
		assertTrue(replies.isEmpty());
	}

	@Test
	public void onlyAnExplicitRequestWithPriorPermissionGetsTheOriginalFile() throws Exception
	{
		Filepath path = mock(Filepath.class);
		when(path.openInputStream()).thenReturn(new ByteArrayInputStream(new byte[] { 1, 2 }));
		ClipTriggers.Trigger trigger = new ClipTriggers.Trigger("plugin", "Title");
		results.listen(trigger, "before-permission", true);
		files = true;
		results.listen(trigger, "link-only", false);
		results.listen(trigger, "file", true);
		results.listen(trigger, null, true);
		results.saved(trigger, "clip.e4d", "local", path);
		assertEquals(3, replies.size());
		assertFalse(replies.get(0).getData().containsKey("openFile"));
		assertFalse(replies.get(1).getData().containsKey("openFile"));
		Callable<?> access = (Callable<?>) replies.get(2).getData().get("openFile");
		now = TimeUnit.SECONDS.toNanos(60) - 1;
		try (InputStream stream = (InputStream) access.call())
		{
			assertEquals(1, stream.read());
			now++;
			assertThrows(IOException.class, () -> stream.read(new byte[1]));
			assertThrows(IOException.class, access::call);
		}
		results.uploaded("clip.e4d", link);
		assertEquals(6, replies.size());
		assertTrue(replies.subList(3, 6).stream().noneMatch(reply -> reply.getData().containsKey("openFile")));
	}

	@Test
	public void changingFileAccessBeforeDispatchKeepsOrdinaryResultsAndUploadReplies()
	{
		files = true;
		List<Runnable> queue = new ArrayList<>();
		PluginClipResults queued = results(queue::add);
		ClipTriggers.Trigger trigger = new ClipTriggers.Trigger("plugin", "Title");
		queued.listen(trigger, "id", true);
		queued.saved(trigger, "clip.e4d", "local", mock(Filepath.class));
		queued.revokeFiles();
		queued.uploaded("clip.e4d", link);
		queue.forEach(Runnable::run);
		assertFalse(replies.get(0).getData().containsKey("openFile"));
		assertEquals("uploaded", replies.get(1).getData().get("status"));
	}

	@Test
	public void fileOpenErrorsOmitPathsAndTurningOffRepliesRevokesExistingAccess() throws Exception
	{
		files = true;
		Filepath path = mock(Filepath.class);
		when(path.openInputStream()).thenThrow(new IOException("private file path"));
		ClipTriggers.Trigger trigger = new ClipTriggers.Trigger("plugin", "Title");
		results.listen(trigger, "id", true);
		results.saved(trigger, "clip.e4d", "local", path);
		Callable<?> access = (Callable<?>) replies.get(0).getData().get("openFile");
		assertFalse(assertThrows(IOException.class, access::call).toString().contains("private file path"));
		results.clear();
		assertEquals("Access to this clip has ended.", assertThrows(IOException.class, access::call).getMessage());
	}

	@Test
	public void onlyRecentClipsCanReturnLinks()
	{
		for (int i = 0; i <= ClipLinks.KEPT; i++) { save("request-" + i, i + ".e4d"); }
		replies.clear();
		results.uploaded("0.e4d", link);
		results.uploaded("1.e4d", link);
		assertEquals(1, replies.size());
		assertEquals("request-1", replies.get(0).getData().get("requestId"));
	}
}
