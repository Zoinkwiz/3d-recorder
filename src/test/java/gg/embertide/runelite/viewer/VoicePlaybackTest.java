package gg.embertide.runelite.viewer;

import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import net.runelite.client.util.Filepath;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class VoicePlaybackTest
{
	private static JsonObject block(double start, byte... bytes)
	{
		JsonObject p = new JsonObject();
		p.addProperty("start_s", start);
		p.addProperty("pcm16le", Base64.getEncoder().encodeToString(bytes));
		return p;
	}

	private static byte[] render(VoiceTrack track, int start, double speed)
	{
		byte[] samples = new byte[8];
		Arrays.fill(samples, (byte) 0xff);
		track.render(samples, 4, start, speed);
		return samples;
	}

	@Test
	public void localAudioUsesSampleTimeAndCannotTravelThroughParty() throws Exception
	{
		String rows = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'}\n"
			+ "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}\n"
			+ "{'type':'osrs.microphone','elapsed_s':1.2,'payload':" + block(1, new byte[]{4, 5, 6, 7}) + "}\n"
			+ "{'type':'mccr.capture_end','elapsed_s':2}\n";
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(out))
		{
			gzip.write(rows.replace('\'', '"').getBytes(StandardCharsets.UTF_8));
		}
		byte[] bytes = out.toByteArray();
		Filepath file = mock(Filepath.class);
		when(file.isFile()).thenReturn(true);
		when(file.openInputStream()).thenReturn(new ByteArrayInputStream(bytes));
		VoiceTrack local = new RecordingReader(TestJson.GSON).read(file).voice;
		assertArrayEquals(new byte[]{0, 0, 4, 5, 6, 7, 0, 0}, render(local, 15_999, 1));
		// A malicious party sender might bypass scene filtering.
		assertTrue(new PartyClip(TestJson.GSON, bytes).recording.voice.empty());
		byte[] scene = PartyClip.scene(TestJson.GSON, new ByteArrayInputStream(bytes));
		try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(scene)))
		{
			String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			assertFalse(text.contains("microphone"));
			assertFalse(text.contains("pcm16le"));
		}
	}

	@Test
	public void onlyASpecifiedAndBoundedCaptureDelayCanPutAudioAheadOfItsRow()
	{
		VoiceTrack shifted = new VoiceTrack();
		JsonObject packet = block(1.5, new byte[]{12, 34});
		shifted.add(packet, 1.1);
		packet.addProperty("timing_ms", 1001);
		shifted.add(packet, 1.1);
		packet.addProperty("timing_ms", 200);
		shifted.add(packet, 1.1);
		assertTrue(shifted.empty());
		packet.addProperty("timing_ms", 500);
		shifted.add(packet, 1.1);
		assertArrayEquals(new byte[]{0, 0, 12, 34, 0, 0, 0, 0}, render(shifted, 23_999, 1));
	}

	@Test
	public void invalidBlocksAreDroppedAndValidBlocksKeepTheirGaps()
	{
		VoiceTrack track = new VoiceTrack();
		JsonObject malformed = block(0, new byte[]{1, 2});
		malformed.addProperty("pcm16le", "!");
		track.add(malformed, 1);
		track.add(block(0, new byte[3202]), 1);
		track.add(block(0, new byte[3]), 1);
		track.add(block(-1, new byte[2]), 1);
		track.add(block(2, new byte[2]), 1);
		assertTrue(track.empty());
		track.add(block(0, new byte[]{1, 2, 3, 4}), 1);
		track.add(block(3.0 / 16_000, new byte[]{5, 6, 7, 8}), 1);
		track.add(block(0, new byte[]{9, 9}), 1);
		assertArrayEquals(new byte[]{1, 2, 3, 4, 0, 0, 5, 6}, render(track, 0, 1));
		assertArrayEquals(new byte[]{1, 2, 1, 2, 3, 4, 3, 4}, render(track, 0, .5));
		assertArrayEquals(new byte[]{1, 2, 0, 0, 7, 8, 0, 0}, render(track, 0, 2));
	}

	private final Queue<Runnable> tasks = new ArrayDeque<>();
	private final ExecutorService worker = mock(ExecutorService.class);
	private final PlaybackClock clock = new PlaybackClock();
	private final VoiceTrack track = new VoiceTrack();

	public VoicePlaybackTest()
	{
		doAnswer(call -> { tasks.add(call.getArgument(0)); return null; }).when(worker).execute(any(Runnable.class));
		clock.load(2, 0);
		clock.play(true, 0);
		track.add(block(0, new byte[]{1, 2, 3, 4, 5, 6}), .1);
		track.add(block(1, new byte[]{7, 8, 9, 10, 11, 12}), 1.1);
	}

	@Test
	public void seekSpeedLoopAndPauseReplaceQueuedSamples()
	{
		SourceDataLine line = mock(SourceDataLine.class);
		when(line.getBufferSize()).thenReturn(3200);
		when(line.available()).thenReturn(3200);
		Queue<byte[]> writes = new ArrayDeque<>();
		when(line.write(any(byte[].class), eq(0), anyInt())).thenAnswer(call -> {
			writes.add(Arrays.copyOf(call.getArgument(0, byte[].class), 4));
			return call.getArgument(2);
		});
		VoicePlayback audio = new VoicePlayback(worker, () -> line);
		audio.sync(new VoiceTrack(), clock, PlaybackMix.DEFAULT);
		assertTrue(tasks.isEmpty());
		audio.sync(track, clock, PlaybackMix.DEFAULT);
		clock.seek(1, 0);
		audio.sync(track, clock, PlaybackMix.DEFAULT);
		assertEquals(1, tasks.size());
		verify(line, never()).start();
		tasks.remove().run();
		assertArrayEquals(new byte[]{7, 8, 9, 10}, writes.remove());
		clock.speed(2, 0);
		audio.sync(track, clock, PlaybackMix.DEFAULT);
		tasks.remove().run();
		assertArrayEquals(new byte[]{7, 8, 11, 12}, writes.remove());
		clock.tick(500_000_000L);
		audio.sync(track, clock, PlaybackMix.DEFAULT);
		tasks.remove().run();
		assertArrayEquals(new byte[]{1, 2, 5, 6}, writes.remove());
		clock.play(false, 500_000_000L);
		audio.sync(track, clock, PlaybackMix.DEFAULT);
		tasks.remove().run();
		verify(line).close();
		assertTrue(writes.isEmpty());
		audio.close();
		verify(worker).shutdown();
	}

	@Test
	public void liveVoiceLevelAndDelayReplaceAlreadyBufferedSamples()
	{
		VoiceTrack pulses = new VoiceTrack();
		pulses.add(block(0, new byte[]{0, -128, -1, 127}), .1);
		pulses.add(block(.001, new byte[]{16, 0, -16, -1}), .1);
		SourceDataLine line = mock(SourceDataLine.class);
		when(line.getBufferSize()).thenReturn(3200);
		when(line.available()).thenReturn(3200);
		Queue<byte[]> writes = new ArrayDeque<>();
		when(line.write(any(byte[].class), eq(0), anyInt())).thenAnswer(call -> {
			writes.add(Arrays.copyOf(call.getArgument(0, byte[].class), 36));
			return call.getArgument(2);
		});
		VoicePlayback audio = new VoicePlayback(worker, () -> line);
		audio.sync(pulses, clock, new PlaybackMix(100, 50, 0));
		tasks.remove().run();
		assertArrayEquals(new byte[]{0, -64, -1, 63}, Arrays.copyOf(writes.remove(), 4));

		// Input is still buffered. A game-only change must not interrupt the voice.
		when(line.available()).thenReturn(1280);
		audio.sync(pulses, clock, new PlaybackMix(0, 50, 0));
		tasks.remove().run();
		assertTrue(writes.isEmpty());
		when(line.available()).thenReturn(1280, 3200);
		audio.sync(pulses, clock, new PlaybackMix(0, 100, 0));
		tasks.remove().run();
		assertArrayEquals(new byte[]{0, -128, -1, 127}, Arrays.copyOf(writes.remove(), 4));

		audio.sync(pulses, clock, new PlaybackMix(0, 100, 1));
		tasks.remove().run();
		byte[] delayed = writes.remove();
		assertArrayEquals(new byte[32], Arrays.copyOf(delayed, 32));
		assertArrayEquals(new byte[]{0, -128, -1, 127}, Arrays.copyOfRange(delayed, 32, 36));
		clock.speed(2, 0);
		audio.sync(pulses, clock, new PlaybackMix(0, 100, 1));
		tasks.remove().run();
		assertArrayEquals(new byte[]{0, -128}, Arrays.copyOfRange(writes.remove(), 16, 18));
		audio.sync(pulses, clock, new PlaybackMix(0, 100, -1));
		tasks.remove().run();
		assertArrayEquals(new byte[]{16, 0}, Arrays.copyOf(writes.remove(), 2));
		assertEquals(0, clock.time(), 0);
		verify(line, times(5)).flush();

		audio.sync(pulses, clock, new PlaybackMix(100, 0, 0));
		tasks.remove().run();
		verify(line).close();
		assertTrue(writes.isEmpty());
		audio.close();
	}

	@Test
	public void noSpeakerDoesNotBreakPlaybackOrRetryUntilResume()
	{
		int[] attempts = {0};
		VoicePlayback audio = new VoicePlayback(worker, () -> { attempts[0]++; throw new LineUnavailableException(); });
		audio.sync(track, clock, PlaybackMix.DEFAULT);
		tasks.remove().run();
		assertTrue(audio.unavailable());
		audio.sync(track, clock, PlaybackMix.DEFAULT);
		tasks.remove().run();
		assertEquals(1, attempts[0]);
		audio.sync(null, clock, PlaybackMix.DEFAULT);
		audio.sync(track, clock, PlaybackMix.DEFAULT);
		tasks.remove().run();
		assertEquals(2, attempts[0]);
		assertTrue(clock.playing());
		audio.close();
		tasks.remove().run();
		assertTrue(tasks.isEmpty());
	}
}
