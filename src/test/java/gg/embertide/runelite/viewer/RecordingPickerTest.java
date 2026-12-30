package gg.embertide.runelite.viewer;

import java.awt.Component;
import java.awt.Container;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import net.runelite.client.util.Filepath;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class RecordingPickerTest
{
	private static final String ID = "-1e2fc152-e722-42c1-86ac-77a46bf050d6";
	private static final String PREFIX = "osrs-20261122-1735-player";

	private static Filepath file(String name, long time) throws IOException
	{
		Filepath file = mock(Filepath.class);
		when(file.isFile()).thenReturn(true);
		when(file.getFileName()).thenReturn(name);
		when(file.getLastModifiedTime()).thenReturn(FileTime.fromMillis(time));
		return file;
	}

	private static RecordingEntry entry(String name, String header, boolean gzip) throws IOException
	{
		Filepath file = file(name, 0);
		byte[] data = (header.replace('\'', '"') + "\nnot another JSON row").getBytes(StandardCharsets.UTF_8);
		if (gzip)
		{
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			try (GZIPOutputStream compressed = new GZIPOutputStream(out)) { compressed.write(data); }
			data = out.toByteArray();
		}
		when(file.openInputStream()).thenReturn(new ByteArrayInputStream(data));
		return RecordingEntry.read(TestJson.GSON, file);
	}

	@Test
	public void newestFirstUsesOnlyCompleteReplayFiles() throws Exception
	{
		Filepath folder = mock(Filepath.class);
		Filepath old = file("old.mccr", 1), clip = file("a.e4d", 2), custom = file("new.embertide", 3);
		Filepath partial = file("work.e4d.partial", 4), other = file("links.json", 5);
		when(folder.walk(1)).thenReturn(Stream.of(old, custom, partial, clip, other));
		assertEquals(List.of("new.embertide", "a.e4d", "old.mccr"), Viewer.recordings(folder));
		verify(old).getLastModifiedTime();
	}

	@Test
	public void clipsUseTheirSavedTitleAndCaptureTimeWhileNamesStaySearchable() throws Exception
	{
		String name = PREFIX + "-clip-level" + ID + ".e4d";
		String when = "2026-11-22T17:35:24.485Z";
		RecordingEntry clip = entry(name, "{'started_at':'" + when + "','clip':{'title':'Fletching level 96'}}", true);
		assertTrue(clip.clip);
		assertEquals(name, clip.name);
		assertEquals("Fletching level 96", clip.title);
		assertEquals(DateTimeFormatter.ofPattern("d MMM uuuu, HH:mm:ss", Locale.ENGLISH)
			.format(Instant.parse(when).atZone(ZoneId.systemDefault())), clip.date);
		assertTrue(clip.matches("  FLETCHING "));
		assertTrue(clip.matches("77a46bf"));
		assertTrue(clip.matches(clip.date));
	}

	@Test
	public void rawClipPreviewReadsOnlyTheHeaderFrame() throws IOException
	{
		Filepath file = file(PREFIX + ID + ".e4d", 0);
		byte[] header = "{'type':'mccr.header','osrs':{},'clip':{'title':'A sailing trip'}}"
			.replace('\'', '"').getBytes(StandardCharsets.UTF_8);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream compressed = new GZIPOutputStream(out))
		{
			compressed.write(new byte[]{'E', '4', 'D', 1, 0, (byte) header.length});
			compressed.write(header);
			compressed.write(99); // A broken later frame does not affect preview.
		}
		when(file.openInputStream()).thenReturn(new ByteArrayInputStream(out.toByteArray()));
		RecordingEntry clip = RecordingEntry.read(TestJson.GSON, file);
		assertTrue(clip.clip);
		assertEquals("A sailing trip", clip.title);
	}

	@Test
	public void manualClipsShowTheirAccountAndCaptureTimeInsteadOfAnAnonymousClipLabel() throws Exception
	{
		RecordingEntry clip = entry(PREFIX + "-clip-clip-key" + ID + ".e4d",
			"{'clip':{'reason':'clip_key','title':'Clip'}}", true);
		assertTrue(clip.clip);
		assertEquals("player · Manual", clip.title);
		assertTrue(clip.date.contains("17:35"));
		assertTrue(clip.matches("manual"));
		RecordingEntry voiced = entry("mic-" + clip.name, "{'clip':{'reason':'clip_key','title':'Clip'}}", true);
		assertTrue(voiced.clip);
		assertEquals(clip.title, voiced.title);
		assertEquals(clip.date, voiced.date);
	}

	@Test
	public void partsCustomNamesAndOlderClipsRemainDistinct() throws Exception
	{
		RecordingEntry part = entry(PREFIX + ID + ".embertide", "{'session':{'part':4}}", false);
		assertFalse(part.clip);
		assertEquals("player · Part 4", part.title);
		assertTrue(part.date.contains("17:35"));
		RecordingEntry custom = entry("My first kill.mccr", "{'session':{'part':3}}", false);
		assertEquals("My first kill", custom.title);
		assertFalse(custom.clip);
		assertTrue(entry(PREFIX + "-clip-death" + ID + ".e4d", "{}", false).clip);
		assertEquals("Legacy", entry("Legacy.mccr", "bad data", false).title);
		assertEquals("Long", entry("Long.mccr", "x".repeat(65536), true).title);
	}

	@Test
	public void filtersAndActionsUseTheSelectedFileEvenWithIdenticalTitles() throws Exception
	{
		String first = PREFIX + "-clip-level" + ID + ".e4d";
		String other = PREFIX + "-clip-skill" + ID + ".e4d";
		String header = "{'clip':{'title':'Level up'}}";
		List<RecordingEntry> entries = List.of(entry(first, header, true), entry(other, header, false),
			entry("My first kill.mccr", "{}", false));
		List<String> actions = new ArrayList<>();
		SwingUtilities.invokeAndWait(() ->
		{
			RecordingPicker picker = new RecordingPicker(entries, first::equals,
				(name, title) -> actions.add("Pin " + name + " " + title),
				(name, title) -> actions.add("Watch " + name + " " + title), () -> actions.add("Close"));
			List<Component> components = new ArrayList<>();
			collect(picker, components);
			JComboBox<?> type = components.stream().filter(JComboBox.class::isInstance).map(JComboBox.class::cast).findFirst().orElseThrow();
			JTextField search = components.stream().filter(JTextField.class::isInstance).map(JTextField.class::cast)
				.filter(JTextField::isEditable).findFirst().orElseThrow();
			JList<?> list = components.stream().filter(JList.class::isInstance).map(JList.class::cast).findFirst().orElseThrow();
			assertEquals(entries.get(0), list.getSelectedValue());
			assertTrue(button(components, "Unpin from Recent clips").isEnabled());
			type.setSelectedItem("Recordings");
			assertEquals(1, list.getModel().getSize());
			assertEquals(entries.get(2), list.getSelectedValue());
			type.setSelectedItem("Clips");
			assertEquals(2, list.getModel().getSize());
			search.setText("no match");
			assertFalse(button(components, "Watch").isEnabled());
			assertFalse(button(components, "Pin to top of Recent clips").isEnabled());
			search.setText("Skill");
			assertEquals(entries.get(1), list.getSelectedValue());
			button(components, "Pin to top of Recent clips").doClick(0);
			button(components, "Watch").doClick(0);
			assertEquals(List.of("Close", "Pin " + other + " Level up", "Close", "Watch " + other + " Level up"), actions);
		});
	}

	@Test
	public void confirmsOnlyTheSelectedPathAndUpdatesUsageAfterDeletion() throws Exception
	{
		Filepath one = file("first.e4d", 1);
		Filepath two = file("second.e4d", 2);
		when(one.size()).thenReturn(2048L);
		when(two.size()).thenReturn(1024L);
		List<RecordingEntry> entries = List.of(RecordingEntry.read(TestJson.GSON, one), RecordingEntry.read(TestJson.GSON, two));
		List<Component> components = new ArrayList<>();
		List<Filepath> deleted = new ArrayList<>();
		CompletableFuture<Void> result = new CompletableFuture<>();
		SwingUtilities.invokeAndWait(() ->
		{
			RecordingPicker picker = new RecordingPicker(entries, name -> false, null, (name, title) -> fail(),
				() -> fail(), entry -> { deleted.add(entry.file); return result; });
			collect(picker, components);
			JList<?> list = components.stream().filter(JList.class::isInstance).map(JList.class::cast).findFirst().orElseThrow();
			assertTrue(hasLabel(components, "2 of 2 shown  ·  3.0 KiB in this folder"));
			assertFalse(picker.confirmDeletion(mock(Filepath.class)));
			assertTrue(picker.confirmDeletion(two));
			assertEquals(entries.get(1), list.getSelectedValue());
			assertTrue(button(components, "Delete file").isVisible());
			assertTrue(deleted.isEmpty());
			button(components, "Keep file").doClick(0);
			list.setSelectedIndex(0);
			button(components, "Delete local…").doClick(0);
			assertTrue(button(components, "Delete file").isVisible());
			button(components, "Keep file").doClick(0);
			assertFalse(button(components, "Delete file").isVisible());
			button(components, "Delete local…").doClick(0);
			list.setSelectedIndex(1);
			assertFalse(button(components, "Delete file").isVisible());
			assertTrue(deleted.isEmpty());
			button(components, "Delete local…").doClick(0);
			button(components, "Delete file").doClick(0);
			assertEquals(List.of(two), deleted);
			assertFalse(list.isEnabled());
			assertFalse(button(components, "Delete file").isEnabled());
			assertEquals(2, list.getModel().getSize());
		});
		result.complete(null);
		SwingUtilities.invokeAndWait(() ->
		{
			assertTrue(hasLabel(components, "1 of 1 shown  ·  2.0 KiB in this folder"));
			assertTrue(button(components, "Watch").isEnabled());
			assertTrue(button(components, "Delete local…").isVisible());
		});
		assertEquals("Unknown", RecordingPicker.size(-1));
		assertEquals("123 B", RecordingPicker.size(123));
		assertEquals("1.0 MiB", RecordingPicker.size(1L << 20));
		assertEquals("2.0 GiB", RecordingPicker.size(2L << 30));
	}

	private static boolean hasLabel(List<Component> components, String text)
	{
		return components.stream().anyMatch(c -> c instanceof JLabel && text.equals(((JLabel) c).getText()));
	}

	private static JButton button(List<Component> components, String text)
	{
		return components.stream().filter(JButton.class::isInstance).map(JButton.class::cast)
			.filter(button -> text.equals(button.getText())).findFirst().orElseThrow();
	}

	private static void collect(Container root, List<Component> components)
	{
		for (Component child : root.getComponents())
		{
			components.add(child);
			if (child instanceof Container) collect((Container) child, components);
		}
	}
}
