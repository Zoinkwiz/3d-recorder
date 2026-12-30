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
			var reader = new gg.embertide.runelite.viewer.RawRecordingReader(gson, in);
			var result = new StringBuilder();
			for (JsonObject row; (row = reader.next()) != null; ) result.append(gson.toJson(row)).append('\n');
			return result.toString();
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

	private JsonObject motion(double at, String samples)
	{
		var row = gson.fromJson("{'type':'osrs.motion','user_id':'player','payload':{'samples':" + samples + "}}", JsonObject.class);
		row.addProperty("elapsed_s", at);
		row.addProperty("id", "test:r" + ((int) at + 1));
		row.addProperty("ts", java.time.Instant.EPOCH.plusSeconds((long) at).toString());
		return row;
	}

	private void checkBinaryClip() throws IOException
	{
		var rows = text().lines().map(line -> gson.fromJson(line, JsonObject.class)).toArray(JsonObject[]::new);
		assertFalse(rows[0].getAsJsonObject("osrs").has("motion_xy"));
		var samples = java.util.Arrays.stream(rows).filter(r -> RowTypes.MOTION.equals(r.get("type").getAsString()))
			.map(r -> r.getAsJsonObject("payload").getAsJsonArray("samples")).toArray(JsonArray[]::new);
		assertEquals(3, samples.length);
		assertEquals(gson.fromJson(BinaryMotionTest.FIRST, JsonArray.class), samples[0]);
		assertEquals(gson.fromJson(BinaryMotionTest.SECOND, JsonArray.class), samples[1]);
		assertEquals(gson.fromJson(BinaryMotionTest.THIRD, JsonArray.class), samples[2]);
	}

	@Test
	public void binaryStateSurvivesPackedBatchesAndTheSavedTail() throws Exception
	{
		var buffer = new ClipBuffer(null, gson, Runnable::run);
		var original = header();
		buffer.open(original);
		buffer.enqueue(motion(0, BinaryMotionTest.FIRST), false);
		for (int i = 0; i < ClipBuffer.BATCH; i++) buffer.enqueue(row(0), false);
		buffer.enqueue(motion(1, BinaryMotionTest.SECOND), false);
		assertTrue(buffer.keep(file(Runnable::run), clip()));
		buffer.enqueue(motion(2, BinaryMotionTest.THIRD), false);
		buffer.finish().get(10, TimeUnit.SECONDS);
		assertFalse(original.getAsJsonObject("osrs").has("motion_xy"));
		checkBinaryClip();
	}

	@Test
	public void trimmedHistoryBuildsFreshBinaryStateAtTheCut() throws Exception
	{
		var history = new ClipHistory(gson, Runnable::run, row -> {}, new java.util.concurrent.atomic.AtomicInteger());
		var source = header();
		source.addProperty("started_at", "2026-12-28T00:00:00Z");
		source.add("spatial", gson.fromJson("{'dimension':'osrs:surface'}", JsonObject.class));
		source.add("session", new JsonObject());
		history.open(source);
		history.enqueue(gson.fromJson("{'type':'player.position','user_id':'player','elapsed_s':0,'payload':{}}", JsonObject.class), false);
		history.enqueue(motion(1, BinaryMotionTest.FIRST), false);
		history.enqueue(motion(61, BinaryMotionTest.SECOND), false);
		history.enqueue(motion(62, BinaryMotionTest.THIRD), false);
		long s = LongClips.SECOND;
		var window = new ClipWindow(gson, List.of(new ClipWindow.Part(0, history)), 2*s, 62*s, 63*s, 1,
			new ClipTriggers.Trigger("clip_key", "Test"));
		window.save(file(Runnable::run)).get(10, TimeUnit.SECONDS);
		checkBinaryClip();
	}

	@Test
	public void overBudgetClipDoesNotOpenAPartialFile() throws Exception
	{
		var buffer = new ClipBuffer(null, gson, Runnable::run);
		buffer.open(header());
		for (int i = 0; i < ClipBuffer.BATCH; i++) { assertTrue(buffer.enqueue(row(i), false)); }
		Filepath folder = mock(Filepath.class);
		when(folder.joinSegment(anyString())).thenReturn(folder);
		var file = new MccrFileRecorder(gson, folder, () -> "clip", Runnable::run, MccrFileRecorder.END_RESERVE + 512);
		assertFalse(buffer.keep(file, clip()));
		org.mockito.Mockito.verify(folder, org.mockito.Mockito.never()).openOutputStream(any(), any());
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

	@Test
	public void onlySmallPartialBatchesSkipCompressionAtTheCut() throws Exception
	{
		for (int size : new int[]{128, 140000})
		{
			var buffer = new ClipBuffer(null, gson, Runnable::run);
			buffer.open(header());
			JsonObject large = row(0);
			large.addProperty("message", "x".repeat(size));
			assertTrue(buffer.enqueue(large, false));
			assertTrue(buffer.enqueue(row(1), false));
			var file = mock(Recorder.class);
			when(file.open(any())).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(null));
			var capture = org.mockito.ArgumentCaptor.forClass(PackedRows.class);
			when(file.adopt(capture.capture())).thenReturn(true);
			assertTrue(buffer.keep(file, clip()));
			var packed = capture.getValue();
			assertEquals(2, packed.rows);
			assertEquals(size == 128 ? 2 : 1, packed.chunks.size());
			var bytes = new ByteArrayOutputStream();
			var encoder = new RowEncoder(gson, true);
			bytes.write(encoder.encode(header()));
			encoder.kept();
			for (var chunk : packed.chunks) chunk.writeTo(bytes);
			var reader = new gg.embertide.runelite.viewer.RawRecordingReader(gson, new ByteArrayInputStream(bytes.toByteArray()));
			reader.next();
			assertEquals(large, reader.next());
			assertEquals(row(1), reader.next());
		}
	}
}
