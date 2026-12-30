package gg.embertide.runelite;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.sound.sampled.Line;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import org.junit.Test;
import static gg.embertide.runelite.Microphone.BYTES;
import static gg.embertide.runelite.Microphone.Status;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class MicrophoneInputsTest
{
	private static void await(BooleanSupplier done) throws InterruptedException
	{
		for (int i = 0; i < 400 && !done.getAsBoolean(); i++) { Thread.sleep(5); }
		assertTrue(done.getAsBoolean());
	}

	private static Mixer.Info descriptor(String name)
	{
		return new Mixer.Info(name, "Mock", "Synthetic device", "1.0") {};
	}

	@Test
	public void inventoryDoesNotOpenLinesAndIdsSurviveReordering() throws Exception
	{
		Mixer.Info first = descriptor("Headset"), second = descriptor("Desk | USB"), speakers = descriptor("Speakers");
		Mixer headset = mock(Mixer.class), desk = mock(Mixer.class), output = mock(Mixer.class);
		when(headset.isLineSupported(any())).thenReturn(true);
		when(desk.isLineSupported(any())).thenReturn(true);
		Map<Mixer.Info, Mixer> mixers = Map.of(first, headset, second, desk, speakers, output);
		AtomicReference<Mixer.Info[]> infos = new AtomicReference<>(new Mixer.Info[]{first, speakers, second});
		AtomicReference<Thread> discovery = new AtomicReference<>();
		MicrophoneInputs inventory = new MicrophoneInputs(() -> {
			discovery.set(Thread.currentThread());
			return infos.get();
		}, mixers::get);
		Microphone mic = new Microphone(System::nanoTime, inventory);
		mic.refreshDevices();
		await(() -> mic.devices().size() == 3);
		assertNotSame(Thread.currentThread(), discovery.get());
		assertEquals("", mic.devices().get(0).id);
		assertEquals("Desk | USB", mic.devices().get(2).name);
		String id = mic.devices().get(2).id;
		assertThrows(UnsupportedOperationException.class, () -> mic.devices().clear());
		verify(desk, never()).open();
		verify(desk, never()).getLine(any());
		verify(headset, never()).getLine(any());

		TargetDataLine line = mock(TargetDataLine.class);
		when(desk.getLine(any())).thenReturn(line);
		when(desk.getTargetLines()).thenReturn(new Line[]{line});
		infos.set(new Mixer.Info[]{second, first});
		assertSame(line, inventory.devices().get(id).line());
		assertEquals("Desk | USB", inventory.nameOf(line));
		infos.set(new Mixer.Info[]{second, first, second});
		assertFalse("identical descriptors are ambiguous", inventory.devices().containsKey(id));
	}

	@Test
	public void aMissingSelectionWaitsForThatDeviceAndNeverUsesTheDefault() throws Exception
	{
		AtomicReference<Map<String, Microphone.Input>> devices = new AtomicReference<>(Map.of());
		AtomicInteger defaultAttempts = new AtomicInteger();
		TargetDataLine desk = mock(TargetDataLine.class);
		when(desk.isOpen()).thenReturn(true);
		Microphone mic = new Microphone(System::nanoTime, new Microphone.Input()
		{
			public TargetDataLine line() throws LineUnavailableException
			{
				defaultAttempts.incrementAndGet();
				throw new LineUnavailableException();
			}
			public Map<String, Microphone.Input> devices() { return devices.get(); }
		}, 300, 30);
		mic.select("Desk|details");
		assertEquals("Desk", mic.selectedName());
		assertEquals(Status.OFF, mic.status());
		try
		{
			mic.enable(true);
			await(() -> mic.status() == Status.RETRYING);
			assertFalse(mic.listening());
			assertEquals("Desk|details", mic.selected());
			devices.set(Map.of("Desk|details", () -> desk));
			await(mic::listening);
			mic.select("Desk|details");
			verify(desk).start();
			assertEquals(0, defaultAttempts.get());
		}
		finally { mic.enable(false); }
		verify(desk, timeout(2000)).close();
	}

	@Test
	public void switchingDuringBackoffOpensTheSelectedDeviceImmediately() throws Exception
	{
		TargetDataLine line = mock(TargetDataLine.class);
		when(line.isOpen()).thenReturn(true);
		AtomicInteger attempts = new AtomicInteger();
		Microphone mic = new Microphone(System::nanoTime, new Microphone.Input()
		{
			public TargetDataLine line() throws LineUnavailableException
			{
				attempts.incrementAndGet();
				throw new LineUnavailableException();
			}
			public Map<String, Microphone.Input> devices() { return Map.of("Desk", () -> line); }
		}, 300, 30_000);
		try
		{
			mic.enable(true);
			await(() -> mic.status() == Status.RETRYING);
			mic.select("Desk");
			await(mic::listening);
			verify(line).start();
			assertEquals(1, attempts.get());
		}
		finally { mic.enable(false); }
		verify(line, timeout(2000)).close();
	}

	@Test
	public void quietSamplesKeepTheInputOpenAndMeterUsesSignedRms() throws Exception
	{
		TargetDataLine line = mock(TargetDataLine.class);
		AtomicInteger next = new AtomicInteger(1);
		when(line.isOpen()).thenReturn(true);
		when(line.available()).thenAnswer(call -> next.get() != 0 ? BYTES : 0);
		when(line.read(any(), eq(0), eq(BYTES))).thenAnswer(call -> {
			byte[] packet = call.getArgument(0);
			if (next.getAndSet(0) == 2)
			{
				for (int i = 1; i < BYTES; i += 2) { packet[i] = (byte) 0xc0; } // -16384
			}
			return BYTES;
		});
		AtomicLong clock = new AtomicLong();
		Microphone mic = new Microphone(() -> clock.addAndGet(100_000_000L), new Microphone.Input()
		{
			public TargetDataLine line() { return line; }
			public String nameOf(TargetDataLine target) { return "USB mic"; }
		});
		try
		{
			mic.enable(true);
			await(() -> mic.status() == Status.QUIET);
			assertTrue(mic.listening());
			assertEquals("System default (USB mic)", mic.selectedName());
			assertEquals(-96, mic.levelDbfs(), 0);
			assertNotNull(mic.poll());
			next.set(2);
			await(() -> mic.status() == Status.LISTENING);
			assertEquals(-6.0206, mic.levelDbfs(), 0.0001);
			byte[] recorded = new byte[BYTES + 1];
			assertEquals(BYTES, mic.poll().copyTo(recorded, 1));
			assertEquals((byte) 0xc0, recorded[BYTES]);
			next.set(1);
			await(() -> mic.status() == Status.QUIET);
			mic.select("missing");
			assertNull(mic.poll());
			assertFalse(mic.listening());
			assertEquals(-96, mic.levelDbfs(), 0);
			verify(line, timeout(2000)).close();
			verify(line).start();
		}
		finally { mic.enable(false); }
		assertEquals(Status.OFF, mic.status());
	}

	@Test
	public void closedAndStalledDriversReconnectButMutedFramesContinue() throws Exception
	{
		TargetDataLine lost = mock(TargetDataLine.class), stalled = mock(TargetDataLine.class), working = mock(TargetDataLine.class);
		when(stalled.isOpen()).thenReturn(true);
		when(working.isOpen()).thenReturn(true);
		when(working.available()).thenAnswer(call -> { Thread.sleep(5); return BYTES; });
		when(working.read(any(), anyInt(), eq(BYTES))).thenReturn(BYTES);
		AtomicInteger calls = new AtomicInteger();
		AtomicLong clock = new AtomicLong();
		Microphone mic = new Microphone(() -> clock.addAndGet(100_000_000L), () -> {
			switch (calls.incrementAndGet())
			{
				case 1: return lost;
				case 2: return stalled;
				default: return working;
			}
		}, 3, 20);
		try
		{
			mic.enable(true);
			await(() -> mic.status() == Status.QUIET);
			verify(lost).close();
			verify(stalled).close();
			verify(working, timeout(2000).atLeast(10)).read(any(), anyInt(), eq(BYTES));
			assertEquals(3, calls.get());
		}
		finally { mic.enable(false); }
		verify(working, timeout(2000)).close();
		assertNull(mic.poll());
	}

	@Test
	public void clockCorrectionMaintainsAContinuousWaveformInBothDirections() throws Exception
	{
		for (int direction : new int[]{-1, 1})
		{
			TargetDataLine line = mock(TargetDataLine.class);
			AtomicInteger frames = new AtomicInteger();
			CountDownLatch drained = new CountDownLatch(1);
			when(line.isOpen()).thenReturn(true);
			when(line.available()).thenAnswer(call -> {
				if (frames.get() > 9000) { drained.countDown(); return 0; }
				return BYTES * 12 - frames.get() * 2;
			});
			when(line.read(any(), eq(0), anyInt())).thenAnswer(call -> {
				byte[] packet = call.getArgument(0);
				int length = call.getArgument(2);
				for (int i = 0; i < length; i += 2)
				{
					int value = -10000 + 2 * frames.getAndIncrement();
					packet[i] = (byte) value;
					packet[i + 1] = (byte) (value >> 8);
				}
				return length;
			});
			// Move the clock by 2 ms after the first of six packets.
			Microphone mic = new Microphone(() -> 1_200_000_000L + (frames.get() == 0 ? 0 : 2_000_000L * direction), () -> line);
			try
			{
				mic.enable(true);
				assertTrue(drained.await(2, TimeUnit.SECONDS));
				assertEquals(9600 - 5 * direction, frames.get());
				int previous = -10002;
				for (int i = 0; i < 6; i++)
				{
					Microphone.Block block = mic.poll();
					assertEquals(i * 100_000_000L, block.start);
					byte[] packet = new byte[BYTES];
					assertEquals(BYTES, block.copyTo(packet, 0));
					for (int j = 0; j < packet.length; j += 2)
					{
						int sample = (packet[j + 1] << 8) | (packet[j] & 255);
						assertTrue(sample - previous >= 1 && sample - previous <= 3);
						previous = sample;
					}
				}
				assertNull(mic.poll());
			}
			finally { mic.enable(false); }
		}
	}

	@Test
	public void anInitialPermissionOrOpenFailureNeedsAnExplicitRetry() throws Exception
	{
		for (Exception failure : new Exception[]{new SecurityException(), new LineUnavailableException()})
		{
			TargetDataLine line = mock(TargetDataLine.class);
			doThrow(failure).when(line).open(Microphone.FORMAT, 4 * BYTES);
			Microphone mic = new Microphone(System::nanoTime, () -> line, 300, 10);
			try
			{
				mic.enable(true);
				await(mic::failed);
				assertEquals(failure instanceof SecurityException ? Status.DENIED : Status.UNAVAILABLE, mic.status());
				for (int i = 0; i < 50; i++) { mic.enable(true); }
				verify(line, after(75).times(1)).open(Microphone.FORMAT, 4 * BYTES);
				verify(line, never()).start();
				assertNull(mic.poll());
			}
			finally { mic.enable(false); }
		}
	}
}
