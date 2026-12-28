package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import gg.embertide.runelite.EmbertidePlugin.SavedFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.zip.GZIPInputStream;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Exercise real RuneLite paths with directories created exclusively for the test. */
public class RecordingFoldersTest
{
	@Rule public final TemporaryFolder temp = new TemporaryFolder();
	private Filepath root, child, external;
	private RecordingFolders folders;
	private final Gson gson = new Gson();

	@Before
	public void setUp() throws IOException
	{
		root = Filepath.Unchecked.getRooted(temp.newFolder("plugin").toPath());
		external = Filepath.Unchecked.getRooted(temp.newFolder("elsewhere").toPath());
		child = root.joinSegment("Raids").joinSegment("Week 1");
		child.createDirectories();
		folders = new RecordingFolders(root);
	}

	@Test
	public void retryVoiceSwitchAfterTruncatedRead() throws Exception
	{
		retryVoiceSwitch(true);
	}

	@Test
	public void retryVoiceSwitchEvenIfReplacementCleanupFails() throws Exception
	{
		retryVoiceSwitch(false);
	}

	private void retryVoiceSwitch(boolean truncated) throws Exception
	{
		Filepath folder = mock(Filepath.class), old = mock(Filepath.class), failed = mock(Filepath.class);
		ByteArrayOutputStream original = new ByteArrayOutputStream();
		when(old.getFileName()).thenReturn("osrs-test.e4d.partial");
		when(old.openOutputStream(any(), any())).thenReturn(original);
		when(old.openInputStream()).thenAnswer(call -> {
			if (truncated) return new ByteArrayInputStream(new byte[0]);
			throw new IOException("read failed");
		}).thenAnswer(call -> new ByteArrayInputStream(original.toByteArray()));
		when(failed.openOutputStream(any(), any())).thenReturn(new ByteArrayOutputStream());
		if (!truncated) doThrow(new IOException("busy")).when(failed).deleteIfExists();
		when(folder.joinSegment(any(String.class))).thenAnswer(call -> {
			String name = call.getArgument(0);
			if (name.endsWith(".partial") && name.startsWith("osrs-")) return old;
			if (name.equals("mic-osrs-test.e4d.partial")) return failed;
			return root.joinSegment(name);
		});
		MccrFileRecorder writer = new MccrFileRecorder(gson, folder, () -> "osrs-test", Runnable::run);
		writer.open(gson.fromJson("{'type':'mccr.header'}", JsonObject.class)).join();
		assertTrue(writer.enqueue(gson.fromJson("{'type':'osrs.microphone'}", JsonObject.class), false));
		CompletionException failure = assertThrows(CompletionException.class, () -> writer.finish().join());
		if (!truncated) assertEquals("read failed", failure.getCause().getMessage());
		verify(old, never()).deleteIfExists();
		writer.finish().join();
		verify(old).deleteIfExists();
		try (var in = new GZIPInputStream(writer.path().openInputStream()))
		{
			String rows = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
			assertEquals("{\"type\":\"mccr.header\"}\n{\"type\":\"osrs.microphone\"}\n", rows);
		}
	}

	@Test
	public void legacyReaderAlreadyWatchingCannotFollowVoice() throws Exception
	{
		MccrFileRecorder writer = new MccrFileRecorder(gson, root, () -> "osrs-20261227-1310", Runnable::run);
		writer.open(gson.fromJson("{'type':'mccr.header'}", JsonObject.class)).join();
		try (var files = root.walk(1);
			InputStream old = files.filter(f -> f.getFileName().endsWith(".partial"))
				.findFirst().orElseThrow().openInputStream())
		{
			JsonObject mic = gson.fromJson("{'type':'osrs.microphone','payload':{'pcm16le':'AQIDBA=='}}", JsonObject.class);
			assertTrue(writer.enqueue(mic, false));
			writer.finish().join();
			assertFalse(ClipShare.contents(old, gson).microphone);
			assertTrue(ClipShare.contents(writer.path().openInputStream(), gson).microphone);
			assertEquals("From 13:10", EmbertidePanel.partName(writer.path().getFileName(), "part"));
		}
	}

	@Test
	public void onlyRecordingsWithMicPacketsLeaveTheLegacyWatch() throws Exception
	{
		JsonObject mic = new JsonObject();
		mic.addProperty("type", RowTypes.MICROPHONE);
		mic.add("payload", gson.fromJson("{\"pcm16le\":\"AQIDBA==\"}", JsonObject.class));
		JsonObject sound = new JsonObject();
		sound.addProperty("type", "osrs.sound");
		for (boolean buffered : List.of(false, true))
		{
			for (boolean voice : List.of(false, true))
			{
				MccrFileRecorder writer = new MccrFileRecorder(gson, root, () -> "osrs-20261227-1200", Runnable::run);
				ClipBuffer clip = new ClipBuffer(null, gson, Runnable::run);
				Recorder target = buffered ? clip : writer;
				target.open(new JsonObject()).join();
				assertTrue(target.enqueue(sound, false));
				if (voice) assertTrue(target.enqueue(mic, false));
				if (buffered) assertTrue(clip.keep(writer, new JsonObject()));
				target.finish().join();
				String name = writer.path().getFileName();
				assertTrue(name.startsWith(voice ? "mic-osrs-" : "osrs-"));
				assertTrue(name.endsWith(".e4d"));
				assertEquals(voice, ClipShare.contents(writer.path().openInputStream(), gson).microphone);
			}
		}
	}

	@Test
	public void folderChangesLeaveFilesAndExternalPermissionsInPlace() throws IOException
	{
		Filepath clip = root.joinSegment("original.e4d");
		clip.write("original");
		folders.select(child.rooted());
		assertEquals(child, folders.current());
		assertEquals("Raids/Week 1", RecordingFolders.relative(root, child));
		assertEquals(child, restored());
		folders.select(external);
		assertEquals(external, folders.current());
		assertEquals(child, restored());
		try (java.util.stream.Stream<Filepath> files = external.walk(1))
		{
			assertFalse(files.anyMatch(Filepath::isFile));
		}
		assertThrows(IOException.class, () -> folders.select(clip));
		assertEquals(external, folders.current());
		folders.select(root);
		assertEquals(root, restored());
		assertEquals(8, clip.size());
	}

	private Filepath restored() throws IOException
	{
		RecordingFolders next = new RecordingFolders(root);
		next.restore();
		return next.current();
	}

	@Test
	public void storedValuesCannotSelectOutsideThePluginDirectory()
	{
		for (String invalid : List.of("/", "/outside", "../other", ".", "a/../b", "a//b", "a\\b", "x:/a"))
		{
			assertNull(RecordingFolders.resolve(root, invalid));
		}
		assertEquals(root, RecordingFolders.resolve(root, null));
	}

	@Test
	public void pinKeepsItsFolderAndOnlyAnAuthorizedLocalChoiceIsRestored() throws IOException
	{
		String name = "boss.e4d";
		for (Filepath dir : List.of(child, external, root)) dir.joinSegment(name).write("same name");
		for (Filepath dir : List.of(child, external))
		{
			SavedFile selected = new SavedFile(name, 2, "Boss").at(dir.joinSegment(name));
			selected.subfolder = RecordingFolders.relative(root, dir);
			RecordingPin pin = new RecordingPin();
			pin.save(root, gson, selected);
			assertTrue(pin.matches(dir, name));
			assertFalse(pin.matches(root, name));
			List<SavedFile> display = new ArrayList<>(List.of(new SavedFile(name, 1, "Other").at(root.joinSegment(name))));
			assertSame(selected, pin.promote(display));
			assertEquals(2, display.size());
			pin.read(root, gson);
			assertEquals(dir.equals(child), pin.matches(dir, name));
			assertFalse(pin.matches(root, name));
		}
	}

	@SuppressWarnings("unchecked")
	private List<SavedFile> addClips(EmbertidePlugin plugin, String... names) throws Exception
	{
		List<SavedFile> recent = (List<SavedFile>) field("savedClips").get(plugin);
		for (String name : names)
		{
			Filepath file = child.joinSegment(name);
			file.write("clip");
			recent.add(new SavedFile(name, 2, "Boss").at(file));
		}
		return recent;
	}

	@Test
	public void clearingRecentsKeepsPinsAndPendingUploadsAndRestoresTheOriginalOrder() throws Exception
	{
		EmbertidePlugin plugin = plugin();
		List<SavedFile> recent = addClips(plugin, "one.e4d", "two.e4d", "checking.e4d", "asking.e4d", "uploading.e4d", "pin.e4d");
		RecordingPin pin = (RecordingPin) field("pin").get(plugin);
		pin.save(root, gson, new SavedFile("pin.e4d", 2, "Boss").at(child.joinSegment("pin.e4d")));
		ClipLinks links = (ClipLinks) field("links").get(plugin);
		links.existingOrBegin("checking.e4d", 0, false);
		links.asking("asking.e4d", ClipLinks.Screen.OMIT, false);
		links.uploading("uploading.e4d", 10);

		List<SavedFile> original = plugin.panelState().clips;
		plugin.clearRecentClips(List.of(original.get(0)));
		assertEquals(original.subList(1, original.size()), plugin.panelState().clips);
		plugin.clearRecentClips(plugin.panelState().clips);
		assertEquals(original.subList(2, original.size()), plugin.panelState().clips);
		pin.save(root, gson, null);
		assertEquals(original.subList(2, original.size()), plugin.panelState().clips);
		assertTrue(plugin.panelState().hasClearedClips);
		assertEquals(original, recent);
		for (SavedFile clip : original) assertEquals(4, clip.path.size());
		addClips(plugin, "new.e4d");
		assertEquals(recent.subList(2, recent.size()), plugin.panelState().clips);
		plugin.restoreRecentClips();
		assertFalse(plugin.panelState().hasClearedClips);
		assertEquals(recent, plugin.panelState().clips);
	}

	@Test
	public void uploadHotkeyBringsBackTheClearedLatestClipForConfirmation() throws Exception
	{
		EmbertidePlugin plugin = plugin();
		field("executor").set(plugin, mock(ScheduledExecutorService.class));
		List<SavedFile> recent = addClips(plugin, "old.e4d", "new.e4d");
		SavedFile older = recent.get(0), latest = recent.get(1);
		plugin.clearRecentClips(List.of(latest));
		assertEquals(List.of(older), plugin.panelState().clips);
		plugin.shareLastClip();
		assertEquals(ClipLinks.Kind.CHECKING, plugin.linkState(latest.name).kind);
		assertEquals(ClipLinks.Kind.NONE, plugin.linkState(older.name).kind);
		assertEquals(recent, plugin.panelState().clips);
	}

	@Test
	public void clearingAndRestoringASharedClipSurvivesRestartWithoutLosingItsLink() throws Exception
	{
		String name = "shared.e4d";
		Filepath file = child.joinSegment(name);
		file.write("clip");
		ClipLinks links = new ClipLinks();
		ClipLinks.Kept kept = new ClipLinks.Kept(name, "Boss", 2, "https://embertide.gg/watch/", Long.MAX_VALUE, "id", "owner");
		kept.subfolder = RecordingFolders.relative(root, child);
		links.ready(kept);
		root.joinSegment(ClipLinks.FILE).write(links.toJson(gson));

		EmbertidePlugin plugin = pluginWithLinks();
		assertEquals(file, plugin.panelState().clips.get(0).path);
		plugin.clearRecentClips(plugin.panelState().clips);
		assertTrue(plugin.panelState().clips.isEmpty());
		assertTrue(plugin.panelState().linksOnly.isEmpty());

		EmbertidePlugin restarted = pluginWithLinks();
		assertTrue(restarted.panelState().clips.isEmpty());
		assertTrue(restarted.panelState().linksOnly.isEmpty());
		assertTrue(restarted.panelState().hasClearedClips);
		assertEquals(ClipLinks.Kind.READY, restarted.linkState(name).kind);
		assertEquals(kept.ownLink(), restarted.keptLink(name).ownLink());
		restarted.restoreRecentClips();
		assertEquals(file, restarted.panelState().clips.get(0).path);
		assertEquals(file, pluginWithLinks().panelState().clips.get(0).path);
		assertEquals(4, file.size());
	}

	private EmbertidePlugin pluginWithLinks() throws Exception
	{
		EmbertidePlugin plugin = plugin();
		field("gson").set(plugin, gson);
		ScheduledExecutorService network = mock(ScheduledExecutorService.class);
		doAnswer(call -> { call.getArgument(0, Runnable.class).run(); return null; }).when(network).execute(any(Runnable.class));
		field("network").set(plugin, network);
		Method readLinks = EmbertidePlugin.class.getDeclaredMethod("readLinks", Filepath.class);
		readLinks.setAccessible(true);
		readLinks.invoke(plugin, root);
		return plugin;
	}

	@Test
	public void deletingOneCopyKeepsTheOtherFileAndItsHostedLink() throws Exception
	{
		EmbertidePlugin plugin = plugin();
		String name = "same.e4d";
		Filepath other = root.joinSegment(name), file = child.joinSegment(name);
		other.write("one");
		file.write("two");
		@SuppressWarnings("unchecked")
		List<SavedFile> recent = (List<SavedFile>) field("savedClips").get(plugin);
		recent.add(new SavedFile(name, 2, "Boss").at(file));
		ClipLinks links = (ClipLinks) field("links").get(plugin);
		ClipLinks.Kept kept = new ClipLinks.Kept(name, "Boss", 2, "https://embertide.gg/watch/", Long.MAX_VALUE, null, null);
		kept.subfolder = RecordingFolders.relative(root, child);
		links.ready(kept);
		ClipLinks restarted = new ClipLinks();
		restarted.read(links.toJson(gson), gson);
		assertEquals(child, RecordingFolders.resolve(root, restarted.kept(name).subfolder));
		plugin.deleteRecording(file, file.size(), file.getLastModifiedTime());
		assertFalse(file.exists());
		assertTrue(other.isFile());
		assertTrue(recent.isEmpty());
		assertSame(kept, links.kept(name));
		assertEquals(List.of(kept), plugin.panelState().linksOnly);
	}

	@Test
	public void deletionRequiresTheSameFinishedFileAndNoPendingUpload() throws Exception
	{
		EmbertidePlugin plugin = plugin();
		for (Filepath file : List.of(root.joinSegment("other.e4d"), child.joinSegment("recording.e4d.partial"),
			child.joinSegment("settings.json"), child.joinSegment("recording.embertide.draft")))
		{
			file.write("unchanged");
			assertThrows(IOException.class, () -> plugin.deleteRecording(file, file.size(), file.getLastModifiedTime()));
			assertTrue(file.isFile());
		}
		String name = "local.mccr";
		Filepath file = child.joinSegment(name);
		file.write("test");
		FileTime stamp = file.getLastModifiedTime();
		assertThrows(IOException.class, () -> plugin.deleteRecording(file, file.size() + 1, stamp));
		assertThrows(IOException.class, () -> plugin.deleteRecording(file, file.size(), FileTime.fromMillis(0)));
		ClipLinks links = (ClipLinks) field("links").get(plugin);
		links.existingOrBegin(name, 0, false);
		assertThrows(IOException.class, () -> plugin.deleteRecording(file, file.size(), stamp));
		links.asking(name, ClipLinks.Screen.OMIT, true);
		assertThrows(IOException.class, () -> plugin.deleteRecording(file, file.size(), stamp));
		links.uploading(name, 1);
		assertThrows(IOException.class, () -> plugin.deleteRecording(file, file.size(), stamp));
		assertTrue(file.isFile());
		links.cancel(name);
		plugin.deleteRecording(file, file.size(), stamp);
		assertFalse(file.exists());
	}

	private static Field field(String name) throws Exception
	{
		Field field = EmbertidePlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	private EmbertidePlugin plugin() throws Exception
	{
		EmbertidePlugin plugin = new EmbertidePlugin();
		folders.select(child);
		field("recordings").set(plugin, folders);
		field("folder").set(plugin, root);
		field("enabled").set(plugin, true);
		field("config").set(plugin, mock(EmbertideConfig.class));
		return plugin;
	}
}
