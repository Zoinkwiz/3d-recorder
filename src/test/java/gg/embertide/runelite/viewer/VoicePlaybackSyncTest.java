package gg.embertide.runelite.viewer;

import com.google.gson.JsonObject;
import gg.embertide.runelite.OsrsCapture;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.SourceDataLine;
import org.junit.Test;
import static gg.embertide.runelite.viewer.VoiceTrack.RATE;
import static org.junit.Assert.*;

/** The output device and the client's 20 ms tick run on independent clocks. */
public class VoicePlaybackSyncTest
{
	private static final int SECONDS = (int) OsrsCapture.MAX_SECONDS;
	private static final int TICKS = SECONDS * 50;
	private static final int PERIOD = 2 * RATE;

	@Test
	public void speakerQueueFollowsTheSceneForAWholeRecordingPart()
	{
		VoiceTrack voice = numberedFrames();
		for (int ppm : new int[]{0, 300, -300})
		{
			run(voice, ppm, false);
			run(voice, ppm, true);
		}
	}

	private static void run(VoiceTrack voice, int ppm, boolean jitter)
	{
		Speaker speaker = new Speaker(ppm);
		PlaybackClock clock = new PlaybackClock();
		clock.load(SECONDS, 0);
		clock.loop(false);
		clock.play(true, 0);
		VoicePlayback playback = new VoicePlayback(new Immediate(), speaker::line);
		Random schedule = new Random(1823);
		int millis = 0;
		try
		{
			for (int tick = 1; tick <= TICKS; tick++)
			{
				clock.tick(millis * 1_000_000L);
				playback.sync(voice, clock, PlaybackMix.DEFAULT);
				// Up to 4 ms either side of the expected tick gives 12–28 ms between updates.
				millis = tick * 20 + (jitter && tick < TICKS ? schedule.nextInt(9) - 4 : 0);
				speaker.playUntil(millis);
			}
			assertFalse(playback.unavailable());
			speaker.check(jitter);
		}
		finally { playback.close(); }
	}

	/** A triangle wave has unit slope even across packet boundaries, so interpolation preserves position.
	 * Zero is reserved for silence. */
	private static VoiceTrack numberedFrames()
	{
		VoiceTrack voice = new VoiceTrack();
		byte[] pcm = new byte[RATE / 10 * 2];
		String[] cycle = new String[20];
		for (int i = 0; i < SECONDS * 10; i++)
		{
			if (i < cycle.length)
			{
				for (int j = 0; j < pcm.length; j += 2)
				{
					int frame = i * RATE / 10 + j / 2;
					int code = 1 + Math.min(frame, PERIOD - frame);
					pcm[j] = (byte) code;
					pcm[j + 1] = (byte) (code >> 8);
				}
				cycle[i] = Base64.getEncoder().encodeToString(pcm);
			}
			JsonObject packet = new JsonObject();
			packet.addProperty("start_s", i / 10.0);
			packet.addProperty("pcm16le", cycle[i % cycle.length]);
			voice.add(packet, (i + 1) / 10.0);
		}
		return voice;
	}

	/** Measure when frames leave the queue, including the effect of flushes on already written audio. */
	private static final class Speaker
	{
		final int ppm;
		final double rate;
		final double[] offsets = new double[TICKS];
		byte[] queue;
		int queued, played, source, flushes, skipped, repeated, jump, silence, count;
		double maximum;

		Speaker(int ppm)
		{
			this.ppm = ppm;
			rate = RATE * (1 + ppm / 1e6);
		}

		SourceDataLine line()
		{
			return (SourceDataLine) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{SourceDataLine.class},
				(proxy, method, args) -> {
					switch (method.getName())
					{
						case "open": queue = new byte[(int) args[1]]; return null;
						case "start": case "close": return null;
						case "getBufferSize": return queue.length;
						case "available": return queue.length - queued;
						case "flush":
							if (queued != 0) flushes++;
							queued = 0;
							return null;
						case "write":
							int length = (int) args[2];
							System.arraycopy(args[0], (int) args[1], queue, queued, length);
							queued += length;
							return length;
						default: throw new AssertionError(method);
					}
				});
		}

		void playUntil(int millis)
		{
			int bytes = 2 * ((int) ((long) millis * (RATE / 1000) * (1_000_000 + ppm) / 1_000_000) - played);
			if (bytes > queued) fail("Speaker underrun at " + millis + " ms");
			for (int i = 0; i < bytes; i += 2, played++)
			{
				int code = sample(i);
				if (code == 0) { silence++; continue; }
				if (silence > 0) fail("Unexpected silence inside a recording at " + millis + " ms");
				// Pick the nearest position on the rising or falling side of the wave.
				int rising = distance(code - 1 - source % PERIOD);
				int falling = distance(PERIOD + 1 - code - source % PERIOD);
				int step = Math.abs(rising) < Math.abs(falling) ? rising : falling;
				// At a turning point the same code occurs on both sides. The following
				// sample tells whether playback is approaching the turn or already past it.
				if (rising != 0 && rising == -falling && i + 4 <= queued)
				{
					int turn = source % PERIOD + 1;
					step = Math.abs(sample(i + 2) - turn) < Math.abs(code - turn) ? -Math.abs(step) : Math.abs(step);
				}
				source += step;
				jump = Math.max(jump, Math.abs(step));
				if (step > 0) skipped += step;
				else repeated -= step;
				double offset = Math.abs(played / rate - source / (double) RATE) * 1000;
				if (i == 0) offsets[count++] = offset;
				maximum = Math.max(maximum, offset);
				source++;
			}
			queued -= bytes;
			System.arraycopy(queue, bytes, queue, 0, queued);
		}

		private int sample(int at)
		{
			return (queue[at] & 255) | (queue[at + 1] & 255) << 8;
		}

		private static int distance(int step)
		{
			if (step > PERIOD / 2) return step - PERIOD;
			if (step < -PERIOD / 2) return step + PERIOD;
			return step;
		}

		void check(boolean jitter)
		{
			Arrays.sort(offsets, 0, count);
			System.out.printf(Locale.ROOT, "speaker %+d ppm, %d s, %s ticks, absolute tick p50/p95 and frame max %.4f/%.4f/%.4f ms, "
				+ "%d flushes, %d skipped, %d repeated, max jump %d frames, end silence %d, unplayed %d%n",
				ppm, SECONDS, jitter ? "12–28ms" : "20ms", offsets[count / 2], offsets[count * 95 / 100], maximum,
				flushes, skipped, repeated, jump, silence, SECONDS * RATE - source);
			assertEquals(TICKS, count);
			assertEquals("Unexpected speaker flush", 0, flushes);
			assertTrue("Maximum output offset " + maximum + " ms", maximum <= (ppm == 0 ? .07 : 1.5));
			assertTrue("Jump of " + jump + " frames", jump <= (ppm == 0 ? 0 : 2));
			assertTrue("Truncated ending", Math.max(silence, SECONDS * RATE - source) <= RATE * .0015);
		}
	}

	/** Isolate queue timing from JVM thread scheduling, running each real sound-worker task to completion. */
	private static final class Immediate extends AbstractExecutorService
	{
		private boolean closed;
		@Override public void execute(Runnable task) { task.run(); }
		@Override public void shutdown() { closed = true; }
		@Override public List<Runnable> shutdownNow() { shutdown(); return List.of(); }
		@Override public boolean isShutdown() { return closed; }
		@Override public boolean isTerminated() { return closed; }
		@Override public boolean awaitTermination(long timeout, TimeUnit unit) { return closed; }
	}
}
