package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import net.runelite.client.util.Filepath;
import org.junit.Test;

/** A clip packed in memory reads the same as the same rows written straight to a file. */
public class ClipBufferTest
{
	private static final int ROWS = 1000, KEPT_AT = 700;
	private final Gson gson = new Gson();
	private final List<ByteArrayOutputStream> files = new ArrayList<>();

	private MccrFileRecorder file(Executor worker) throws IOException
	{
		Filepath folder = mock(Filepath.class);
		when(folder.joinSegment(anyString())).thenReturn(folder);
		when(folder.openOutputStream(any(), any())).thenAnswer(call ->
		{
			files.add(new ByteArrayOutputStream());
			return files.get(files.size() - 1);
		});
		when(folder.openInputStream()).thenAnswer(call -> new ByteArrayInputStream(files.get(files.size() - 2).toByteArray()));
		return new MccrFileRecorder(gson, folder, () -> "clip", worker);
	}

	private static JsonObject header()
	{
		JsonObject header = new JsonObject();
		header.addProperty("type", RowTypes.HEADER);
		header.add("osrs", new JsonObject());
		return header;
	}

	private static JsonObject clip()
	{
		JsonObject clip = new JsonObject();
		clip.addProperty("title", "Death");
		return clip;
	}

	/** Three players walking, whose compacted positions each follow on from the row before; every tenth row is another kind. */
	private static JsonObject row(int i)
	{
		JsonObject payload = new JsonObject();
		JsonObject row = new JsonObject();
		row.addProperty("id", i);
		row.addProperty("type", i % 10 == 0 ? "chat.message" : RowTypes.MOTION);
		if (i % 10 == 0) { payload.addProperty("text", "caf\u00e9 " + i); }
		else
		{
			JsonArray samples = new JsonArray();
			for (int p = 0; p < 3; p++)
			{
				JsonArray sample = new JsonArray();
				sample.add("player:" + p);
				sample.add(3160 + p + i / 32.0);
				sample.add(3480 - i / 64.0);
				sample.add(0);
				samples.add(sample);
			}
			payload.add("samples", samples);
		}
		row.add("payload", payload);
		return row;
	}

	private String text() throws IOException
	{
		try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(files.get(files.size() - 1).toByteArray())))
		{
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private String straight() throws Exception
	{
		MccrFileRecorder file = file(Runnable::run);
		JsonObject header = header();
		header.add("clip", clip());
		file.open(header);
		for (int i = 0; i < ROWS; i++) { assertTrue(file.enqueue(row(i), false)); }
		file.finish().get(10, TimeUnit.SECONDS);
		return text();
	}

	private void clipped(Executor packer, Executor writer, boolean breakFile) throws Exception
	{
		ClipBuffer buffer = new ClipBuffer(null, gson, packer);
		buffer.open(header());
		for (int i = 0; i < KEPT_AT; i++) { assertTrue(buffer.enqueue(row(i), false)); }
		MccrFileRecorder file = file(writer);
		assertTrue(buffer.keep(file, clip()));
		assertTrue(buffer.kept());
		for (int i = KEPT_AT; i < ROWS; i++) { assertTrue(buffer.enqueue(row(i), false)); }
		if (breakFile)
		{
			file.dropStream();
		}
		buffer.finish().get(10, TimeUnit.SECONDS);
	}

	@Test
	public void aClipReadsLikeAStraightRecording() throws Exception
	{
		String straight = straight();
		assertEquals(ROWS + 1, straight.lines().count());
		clipped(Runnable::run, Runnable::run, false);
		assertEquals(straight, text());
	}

	@Test
	public void rowsStayInOrderOnAWorkerWithManyThreads() throws Exception
	{
		String straight = straight();
		ExecutorService many = Executors.newFixedThreadPool(4);
		try
		{
			for (int i = 0; i < 20; i++)
			{
				clipped(many, many, false);
				assertEquals(straight, text());
			}
		}
		finally { many.shutdownNow(); }
	}

	@Test
	public void aClipIsWholeWhenTheWorkerNeverPacked() throws Exception
	{
		String straight = straight();
		clipped(task -> { }, Runnable::run, false);
		assertEquals(straight, text());
		clipped(task -> { throw new RejectedExecutionException(); }, Runnable::run, false);
		assertEquals(straight, text());
	}

	@Test
	public void aBrokenFileIsRebuiltWithItsPackedRows() throws Exception
	{
		String straight = straight();
		int before = files.size();
		clipped(Runnable::run, Runnable::run, true);
		assertEquals("rebuilt in a second file", before + 2, files.size());
		assertEquals(straight, text());
	}

	@Test
	public void aBusyCrowdPacksBeforeTheUsualRowLimit()
	{
		List<Runnable> waiting = new ArrayList<>();
		ClipBuffer buffer = new ClipBuffer(null, gson, waiting::add);
		buffer.open(header());
		JsonObject motion = row(1);
		JsonArray crowd = motion.getAsJsonObject("payload").getAsJsonArray("samples");
		while (crowd.size() < 500) { crowd.add(crowd.get(0)); }
		for (int i = 0; i < 10; i++) { assertTrue(buffer.enqueue(motion, false)); }
		assertEquals(1, waiting.size());
		waiting.remove(0).run();
		assertTrue(buffer.enqueue(motion, false));
		assertTrue(waiting.isEmpty());
	}

	@Test
	public void aDroppedBufferTakesNoMoreRows() throws Exception
	{
		List<Runnable> waiting = new ArrayList<>();
		ClipBuffer buffer = new ClipBuffer(null, gson, waiting::add);
		buffer.open(header());
		for (int i = 0; i < ClipBuffer.BATCH; i++) { buffer.enqueue(row(i), false); }
		assertEquals(1, waiting.size());
		buffer.finish();
		waiting.get(0).run();
		assertEquals(0, buffer.size());
		assertFalse(buffer.enqueue(row(0), false));
		assertFalse(buffer.keep(file(Runnable::run), clip()));
	}
}
