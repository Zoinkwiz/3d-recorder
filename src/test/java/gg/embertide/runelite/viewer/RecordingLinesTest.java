package gg.embertide.runelite.viewer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public class RecordingLinesTest
{
	private RecordingReader.Lines rows(String value)
	{
		return new RecordingReader.Lines(new BufferedReader(new StringReader(value)));
	}

	@Test
	public void emptyRowsAndNoFinalNewline() throws Exception
	{
		assertNull(rows("").next());
		RecordingReader.Lines in = rows("\n\nabc\r\nxyz");
		assertEquals("", in.next());
		assertEquals("", in.next());
		assertEquals("abc\r", in.next());
		assertEquals("xyz", in.next());
		assertNull(in.next());
		assertNull(in.next());
	}

	@Test
	public void readsRowsAndLineBreaksAcrossChunkBoundaries() throws Exception
	{
		Random random = new Random(48);
		String[] expected = new String[40];
		for (int i = 0; i < expected.length; i++)
		{
			expected[i] = "a".repeat(i == 0 ? 16383 : i == 1 ? 16384 : random.nextInt(64000)) + (i < 2 ? "" : "𐐷");
		}
		RecordingReader.Lines in = rows(String.join("\n", expected) + "\n");
		for (String entry : expected) assertEquals(entry, in.next());
		assertNull(in.next());
	}

	@Test
	public void acceptsExactLimitAndRejectsExtraCharacterBeforeReturning() throws Exception
	{
		String max = "x".repeat(RecordingReader.MAX_LINE);
		assertEquals(max, rows(max).next());
		RecordingReader.Lines in = rows("prefix\n" + max + "\nnext");
		assertEquals("prefix", in.next());
		assertEquals(max, in.next());
		assertEquals("next", in.next());
		assertThrows(IOException.class, () -> rows(max + "x").next());
		assertThrows(IOException.class, () -> rows(max + "x\n").next());
	}
}
