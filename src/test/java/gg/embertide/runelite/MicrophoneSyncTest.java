package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import gg.embertide.runelite.viewer.VoiceSyncProbe;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.TargetDataLine;
import net.runelite.api.Client;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.util.Filepath;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** One hour per device clock. No physical audio devices, real-time waits or files on disk. */
public class MicrophoneSyncTest
{
	private static final long SECOND = 1_000_000_000L;
	private static final int HOUR = 3600, PART = (int) OsrsCapture.MAX_SECONDS;
	private static final int GAP = 1700;
	private static final long CLIP_START = (PART - 60) * SECOND + 15_000_000;
	private static final Gson GSON = new Gson();

	/** Include a complete packet just before rollover and the first 5 ms of each new part and clip. */
	private static double pulseTime(int second)
	{
		if (second == PART - 60) return CLIP_START / 1e9 + .005;
		if (second % PART == 0) return second + .005;
		if (second % PART == PART - 1) return second + .875;
		return second + .37;
	}

	@Test
	public void markersStayAlignedAcrossAnHourOfRecordingAndAnOverlappingClip() throws Exception
	{
		for (int ppm : new int[]{0, 300, -300})
		{
			new Device(ppm).exercise(ppm);
		}
	}

	/** The independent source clock emits the second number as a single nonzero PCM sample. */
	private static final class Device
	{
		final double rate;
		final Random schedule = new Random(1823);
		final CompletableFuture<Void> closed = new CompletableFuture<>();
		final Part[] parts = new Part[HOUR / PART];
		final Part clip;
		long now;
		int consumed, produced, pulse;
		final Microphone mic = new Microphone(() -> now, this::line);

		Device(int ppm) throws Exception
		{
			rate = Microphone.RATE * (1 + ppm / 1e6);
			for (int i = 0; i < parts.length; i++) parts[i] = new Part(i * SECOND * PART, i + 1);
			// Opens inside a microphone packet, straddling the first part boundary.
			clip = new Part(CLIP_START, 0);
		}

		void exercise(int ppm) throws Exception
		{
			mic.enable(true);
			try
			{
				closed.get(60, TimeUnit.SECONDS);
				assertEquals(HOUR * SECOND, now);
				assertFalse(mic.failed());
			}
			finally { mic.enable(false); }

			double[] errors = new double[HOUR];
			Arrays.fill(errors, Double.NaN);
			for (Part part : parts) part.measure(errors);
			assertTrue(Double.isNaN(errors[GAP]) && Double.isNaN(errors[GAP + 1]));
			report("recording", ppm, errors, HOUR - 2);
			Arrays.fill(errors, Double.NaN);
			clip.measure(errors);
			report("clip", ppm, errors, clip.seconds);
		}

		TargetDataLine line()
		{
			return (TargetDataLine) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{TargetDataLine.class},
				(proxy, method, args) -> {
					try
					{
						switch (method.getName())
						{
							case "open": case "start": return null;
							case "isOpen": return true;
							case "available": return available();
							case "read": return read((byte[]) args[0], (int) args[1], (int) args[2]);
							case "close": closed.complete(null); return null;
							default: throw new AssertionError(method);
						}
					}
					catch (Throwable error)
					{
						closed.completeExceptionally(error);
						throw error;
					}
				});
		}

		int available()
		{
			if (consumed == produced)
			{
				// Drain once per wake-up, not once per 100 ms packet. Some reads span several packets.
				for (Microphone.Block block; (block = mic.poll()) != null; )
				{
					for (Part part : parts) part.accept(block, now);
					clip.accept(block, now);
				}
				// Like onGameTick, drain the available packets before checking time limits.
				for (Part part : parts) part.advance(now);
				clip.advance(now);
				if (now == HOUR * SECOND)
				{
					mic.enable(false);
					return 0;
				}
				if (now == GAP * SECOND)
				{
					now += 2 * SECOND;
					consumed = (int) (now / 1e9 * rate);
				}
				long limit = now < GAP * SECOND ? GAP * SECOND : HOUR * SECOND;
				now = Math.min(limit, now + (5 + schedule.nextInt(375)) * 1_000_000L);
				produced = (int) (now / 1e9 * rate);
			}
			return 2 * (produced - consumed);
		}

		int read(byte[] pcm, int offset, int length)
		{
			Arrays.fill(pcm, offset, offset + length, (byte) 0);
			int end = consumed + length / 2;
			while (Math.round(pulseTime(pulse) * rate) < end)
			{
				int frame = (int) Math.round(pulseTime(pulse) * rate);
				pulse++;
				if (frame < consumed) continue; // No samples during the device outage.
				int at = offset + 2 * (frame - consumed);
				pcm[at] = (byte) pulse;
				pcm[at + 1] = (byte) (pulse >> 8);
			}
			consumed = end;
			return length;
		}
	}

	private static final class Part
	{
		final Filepath file = mock(Filepath.class);
		final MccrFileRecorder writer = new MccrFileRecorder(GSON, file, () -> "sync", Runnable::run);
		final ClipBuffer clip;
		final OsrsCapture capture;
		final long start;
		final int seconds;
		long clock;

		Part(long start, int part) throws Exception
		{
			this.start = clock = start;
			clip = part == 0 ? new ClipBuffer(null, GSON, Runnable::run) : null;
			seconds = clip == null ? PART : (int) ClipBuffers.MAX_CLIP_S;
			// Enabling voice can copy a flushed prefix to a new mic-prefixed partial.
			// Each CREATE_NEW file needs its own bytes until the final move.
			when(file.joinSegment(anyString())).thenAnswer(call ->
			{
				String name = call.getArgument(0);
				if (!name.endsWith(".partial")) return file;
				var partial = mock(Filepath.class);
				var compressed = new ByteArrayOutputStream();
				when(partial.getFileName()).thenReturn(name);
				when(partial.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)).thenReturn(compressed);
				when(partial.openInputStream()).thenAnswer(read -> new ByteArrayInputStream(compressed.toByteArray()));
				doAnswer(move ->
				{
					when(file.openInputStream()).thenAnswer(read -> new ByteArrayInputStream(compressed.toByteArray()));
					return null;
				}).when(partial).moveTo(file);
				return partial;
			});
			when(file.isFile()).thenReturn(true);
			Client client = mock(Client.class);
			EmbertideConfig config = mock(EmbertideConfig.class);
			when(config.fightNames()).thenReturn("");
			WorldView view = mock(WorldView.class);
			IndexedObjectSet<?> empty = mock(IndexedObjectSet.class);
			when(empty.iterator()).thenAnswer(call -> Collections.emptyIterator());
			doReturn(empty).when(view).npcs();
			doReturn(empty).when(view).players();
			when(client.getTopLevelWorldView()).thenReturn(view);
			Player player = mock(Player.class);
			when(client.getLocalPlayer()).thenReturn(player);
			when(player.getWorldLocation()).thenReturn(new WorldPoint(3200, 3200, 0));
			capture = new OsrsCapture(client, clip == null ? writer : clip, config, "osrs:surface", "Me", 301,
				"sync", Math.max(1, part), new HashMap<>(), seconds);
			capture.session().clock(() -> clock, () -> Instant.EPOCH.plusNanos(clock));
			capture.start();
			assertTrue(capture.tick(true));
		}

		void advance(long now)
		{
			if (now < start || !capture.opened()) return;
			clock = now;
			if (clip != null && !clip.kept() && now >= start + 60 * SECOND)
			{
				assertTrue(clip.keep(writer, new JsonObject()));
			}
			if (now >= start + seconds * SECOND) capture.tick(false);
		}

		void accept(Microphone.Block block, long now)
		{
			if (now < start || block.start >= start + seconds * SECOND) return;
			clock = now;
			capture.microphone(block);
		}

		void measure(double[] errors) throws Exception
		{
			assertEquals("time limit", capture.reason());
			assertEquals(Recorder.State.COMPLETE, writer.state());
			VoiceSyncProbe.scan(file, seconds, (id, time) -> {
				int second = id - 1;
				assertTrue("Duplicate marker " + id, Double.isNaN(errors[second]));
				errors[second] = (start / 1e9 + time - pulseTime(second)) * 1000;
			});
		}
	}

	private static void report(String label, int ppm, double[] errors, int expected)
	{
		double[] signed = Arrays.stream(errors).filter(Double::isFinite).toArray();
		double[] abs = Arrays.stream(signed).map(Math::abs).sorted().toArray();
		int count = abs.length;
		assertTrue(count > 0);
		double max = abs[count - 1];
		System.out.printf(Locale.ROOT, "%s %+d ppm, %d/%d pulses, signed first/last %+.4f/%+.4f ms, absolute p50/p95/max %.4f/%.4f/%.4f ms%n",
			label, ppm, count, expected, signed[0], signed[count - 1], abs[count / 2], abs[(int) (count * .95)], max);
		assertEquals("Missing or unexpected marker", expected, count);
		assertTrue("Maximum marker offset " + max + " ms", max <= (ppm == 0 ? .07 : 1.5));
	}
}
