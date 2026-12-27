package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;
import org.junit.Test;
import static gg.embertide.runelite.Microphone.BYTES;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class MicrophoneTest
{
	@Test
	public void captureTimingNeverImportsAudioFromBeforeTheFile()
	{
		MccrSession session = new MccrSession("surface", 60);
		session.clock(() -> 1_000_000_000L, Instant::now);
		session.rebase();
		byte[] data = {1, 2, 3, 4, 5, 6};
		Microphone.Block early = new Microphone.Block(999_937_500L, data);
		JsonObject later = early.forSession(session, 350);
		assertEquals(.35, later.get("start_s").getAsDouble(), 1e-9);
		assertEquals(350, later.get("timing_ms").getAsInt());
		assertArrayEquals(new byte[]{3, 4, 5, 6}, Base64.getDecoder().decode(later.get("pcm16le").getAsString()));
		assertNull(early.forSession(session, -50));
		assertNull(new Microphone.Block(900_000_000L, data).forSession(session, 1000));
		JsonObject earlier = new Microphone.Block(1_099_937_500L, data).forSession(session, -100);
		assertEquals(0, earlier.get("start_s").getAsDouble(), 1e-9);
		assertArrayEquals(new byte[]{3, 4, 5, 6}, Base64.getDecoder().decode(earlier.get("pcm16le").getAsString()));
	}

	@Test
	public void overlappingBuffersTrimSamplesFromBeforeTheyOpened()
	{
		MccrSession session = new MccrSession("surface", 60);
		session.clock(() -> 1_000_000_000L, Instant::now);
		session.rebase();
		byte[] data = {1, 2, 3, 4, 5, 6};
		assertNull(new Microphone.Block(0, data).forSession(session));
		JsonObject first = new Microphone.Block(999_937_500L, data).forSession(session);
		assertEquals(0, first.get("start_s").getAsDouble(), 0);
		assertArrayEquals(new byte[]{3, 4, 5, 6}, Base64.getDecoder().decode(first.get("pcm16le").getAsString()));
		assertEquals(2.5, new Microphone.Block(3_500_000_000L, data).forSession(session).get("start_s").getAsDouble(), 0);
	}

	@Test
	public void queuedSamplesUseTheDeviceBacklogAndStayBounded() throws Exception
	{
		TargetDataLine line = mock(TargetDataLine.class);
		CountDownLatch empty = new CountDownLatch(1);
		AtomicInteger blocks = new AtomicInteger(12);
		when(line.isOpen()).thenReturn(true);
		when(line.available()).thenAnswer(call -> {
			if (blocks.get() == 0) { empty.countDown(); }
			return blocks.get() * BYTES;
		});
		when(line.read(any(byte[].class), eq(0), eq(BYTES))).thenAnswer(call -> {
			blocks.decrementAndGet();
			return BYTES;
		});
		Microphone mic = new Microphone(() -> 2_000_000_000L, () -> line);
		try
		{
			mic.enable(true);
			mic.enable(true);
			assertTrue(empty.await(2, TimeUnit.SECONDS));
			assertTrue(mic.listening());
			for (int i = 0; i < 10; i++) { assertEquals(1_000_000_000L + i * 100_000_000L, mic.poll().start); }
			assertNull(mic.poll());
			verify(line).start();
		}
		finally { mic.enable(false); }
		verify(line, timeout(2000)).close();
	}

	@Test
	public void deviceBuffersSmallerThanAPacketStillProduceTimedAudio() throws Exception
	{
		TargetDataLine line = mock(TargetDataLine.class);
		AtomicInteger parts = new AtomicInteger();
		CountDownLatch written = new CountDownLatch(1);
		when(line.isOpen()).thenReturn(true);
		when(line.available()).thenAnswer(call -> {
			if (parts.get() == 4) { written.countDown(); return 0; }
			return BYTES / 4;
		});
		when(line.read(any(byte[].class), anyInt(), eq(BYTES / 4))).thenAnswer(call -> {
			byte[] packet = call.getArgument(0);
			packet[call.getArgument(1, Integer.class)] = (byte) parts.incrementAndGet();
			return BYTES / 4;
		});
		Microphone mic = new Microphone(() -> (parts.get() + 1) * 25_000_000L, () -> line);
		try
		{
			mic.enable(true);
			assertTrue(written.await(1, TimeUnit.SECONDS));
			MccrSession session = new MccrSession("surface", 60);
			session.clock(() -> 0, Instant::now);
			session.rebase();
			JsonObject row = mic.poll().forSession(session);
			assertEquals(0, row.get("start_s").getAsDouble(), 0);
			byte[] data = Base64.getDecoder().decode(row.get("pcm16le").getAsString());
			for (int i = 0; i < 4; i++) { assertEquals(i + 1, data[i * BYTES / 4]); }
		}
		finally { mic.enable(false); }
	}

	@Test
	public void revocationWhileOpeningNeverStartsTheLine() throws Exception
	{
		TargetDataLine line = mock(TargetDataLine.class);
		CountDownLatch opening = new CountDownLatch(1), ready = new CountDownLatch(1);
		doAnswer(call -> {
			opening.countDown();
			ready.await(2, TimeUnit.SECONDS);
			return null;
		}).when(line).open(Microphone.FORMAT, BYTES * 4);
		Microphone mic = new Microphone(System::nanoTime, () -> line);
		mic.enable(true);
		assertTrue(opening.await(2, TimeUnit.SECONDS));
		mic.enable(false);
		ready.countDown();
		verify(line, timeout(2000)).close();
		verify(line, never()).start();
		assertNull(mic.poll());
	}

	@Test
	public void unavailableDeviceDoesNotPromptEveryTick() throws Exception
	{
		assertFalse(mock(EmbertideConfig.class, CALLS_REAL_METHODS).recordMicrophone());
		AtomicInteger attempts = new AtomicInteger();
		Microphone mic = new Microphone(System::nanoTime, () -> {
			attempts.incrementAndGet();
			throw new LineUnavailableException();
		});
		mic.enable(false);
		assertEquals(0, attempts.get());
		mic.enable(true);
		for (int i = 0; i < 200 && !mic.failed(); i++) { Thread.sleep(5); }
		assertTrue(mic.failed());
		for (int i = 0; i < 50; i++) { mic.enable(true); }
		assertFalse(mic.listening());
		assertEquals(1, attempts.get());
		mic.enable(false);
		assertFalse(mic.failed());
	}
}
