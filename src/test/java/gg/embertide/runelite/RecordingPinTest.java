package gg.embertide.runelite;

import com.google.gson.Gson;
import gg.embertide.runelite.EmbertidePlugin.SavedFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class RecordingPinTest
{
	private final Gson gson = new Gson();
	private final Filepath folder = mock(Filepath.class);
	private final Filepath file = mock(Filepath.class);
	private final Filepath draft = mock(Filepath.class);
	private final Filepath replay = mock(Filepath.class);
	private final RecordingPin pin = new RecordingPin();
	private final SavedFile boss = new SavedFile("My boss kill.embertide", 512, "Boss kill", true);
	private final SavedFile recent = new SavedFile("new.e4d", 20, "My clip");
	private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

	@Before
	public void setup() throws Exception
	{
		when(folder.joinSegment(RecordingPin.FILE)).thenReturn(file);
		when(folder.joinSegment(RecordingPin.FILE + ".draft")).thenReturn(draft);
		when(folder.joinSegment(boss.name)).thenReturn(replay);
		when(file.isFile()).thenReturn(true);
		when(file.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(bytes.toByteArray()));
		when(draft.openOutputStream()).thenAnswer(call -> { bytes.reset(); return bytes; });
		when(replay.isFile()).thenReturn(true);
	}

	@Test
	public void survivesRestartAndUnpinsWithoutChangingRecordings() throws Exception
	{
		pin.save(folder, gson, boss);
		RecordingPin restored = new RecordingPin();
		restored.read(folder, gson);
		List<SavedFile> display = new ArrayList<>(List.of(recent));
		SavedFile top = restored.promote(display);
		assertTrue(restored.matches(boss.name));
		assertSame(top, display.get(1));
		assertEquals(boss.title, top.title);
		assertEquals(boss.seconds, top.seconds, 0);
		assertTrue(top.hasMicrophone);
		restored.save(folder, gson, null);
		pin.read(folder, gson);
		assertFalse(pin.matches(boss.name));
		assertNull(pin.promote(new ArrayList<>()));
		verify(replay, never()).openOutputStream();
		verify(replay, never()).delete();
	}

	@Test
	public void existingClipIsShownOnceAndKeepsItsActions() throws Exception
	{
		pin.save(folder, gson, boss);
		SavedFile original = new SavedFile(boss.name, 20, "Saved clip");
		List<SavedFile> history = List.of(original, recent);
		List<SavedFile> display = new ArrayList<>(history);
		assertNotSame(original, pin.promote(display));
		assertEquals(List.of(recent, original), display);
		assertEquals(List.of(original, recent), history);
	}

	@Test
	public void missingAndInvalidNamesCannotBecomeShortcuts() throws Exception
	{
		for (String name : List.of("../boss.e4d", "folder\\boss.e4d", "clip-links.json", "unfinished.partial"))
		{
			bytes.reset();
			bytes.write(gson.toJson(new SavedFile(name, 2, "Boss")).getBytes(StandardCharsets.UTF_8));
			pin.read(folder, gson);
			assertNull(pin.promote(new ArrayList<>()));
			verify(folder, never()).joinSegment(name);
		}
		pin.save(folder, gson, boss);
		when(replay.isFile()).thenReturn(false);
		pin.read(folder, gson);
		assertNull(pin.promote(new ArrayList<>()));
	}

	@Test
	public void failedWriteKeepsTheLastPin() throws Exception
	{
		pin.save(folder, gson, boss);
		when(draft.openOutputStream()).thenThrow(new IOException("Full"));
		assertThrows(IOException.class, () -> pin.save(folder, gson, null));
		assertTrue(pin.matches(boss.name));
	}
}
