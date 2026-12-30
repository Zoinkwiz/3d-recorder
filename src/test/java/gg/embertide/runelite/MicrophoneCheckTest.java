package gg.embertide.runelite;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import net.runelite.client.util.Filepath;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class MicrophoneCheckTest
{
	private static void await(MicrophoneCheck check) throws InterruptedException
	{
		for (int i = 0; i < 500 && check.active(); i++) { Thread.sleep(10); }
		assertFalse(check.active());
	}

	@Test
	public void playsThreeSecondsOnlyAfterClosingInputAndClearsTestData() throws Exception
	{
		TargetDataLine line = mock(TargetDataLine.class);
		AtomicInteger packets = new AtomicInteger();
		Microphone mic = new Microphone(() -> (packets.get() + 1) * 100_000_000L, () -> line);
		when(line.isOpen()).thenReturn(true);
		when(line.available()).thenReturn(Microphone.BYTES);
		when(line.read(any(), anyInt(), anyInt())).thenAnswer(call -> {
			Arrays.fill(call.getArgument(0, byte[].class), (byte) 48);
			packets.incrementAndGet();
			Thread.sleep(3);
			return Microphone.BYTES;
		});
		SourceDataLine speaker = mock(SourceDataLine.class);
		byte[][] played = new byte[1][];
		AtomicInteger written = new AtomicInteger();
		when(speaker.getBufferSize()).thenReturn(Microphone.BYTES);
		when(speaker.available()).thenReturn(0, Microphone.BYTES);
		when(speaker.write(any(), anyInt(), anyInt())).thenAnswer(call -> {
			assertEquals(Microphone.Status.OFF, mic.status());
			assertNull(mic.poll());
			played[0] = call.getArgument(0);
			assertEquals(written.get(), (int) call.getArgument(1));
			int size = call.getArgument(2);
			assertTrue(size > 0 && size <= Microphone.BYTES);
			assertEquals(48, played[0][0]);
			assertEquals(48, played[0][played[0].length - 1]);
			int accepted = Math.min(size, 2400);
			written.addAndGet(accepted);
			return accepted;
		});
		MicrophoneCheck check = new MicrophoneCheck(() -> speaker);
		check.start(mic);
		check.start(mic);
		await(check);
		verify(line, timeout(2000)).close();
		verify(speaker).open(Microphone.FORMAT, Microphone.BYTES);
		verify(speaker).start();
		assertEquals(96_000, written.get());
		verify(speaker).close();
		assertEquals("Mic level OK", check.message());
		assertNotNull(check.advice());
		assertArrayEquals(new byte[96_000], played[0]);
	}

	@Test
	public void separatesSilenceFromQuietAndLoudInputs()
	{
		byte[] pcm = new byte[30 * Microphone.BYTES];
		assertEquals("No mic signal", MicrophoneCheck.diagnose(pcm));
		ShortBuffer samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
		for (int i = 0; i < samples.limit(); i++) { samples.put(i, (short) (i % 2 == 0 ? 100 : -100)); }
		assertEquals("Mic too quiet", MicrophoneCheck.diagnose(pcm));
		for (int i = 0; i < samples.limit(); i++) { samples.put(i, (short) (i % 2 == 0 ? 30000 : -30000)); }
		assertEquals("Mic too loud", MicrophoneCheck.diagnose(pcm));
	}

	@Test
	public void warnsAboutBriefClippingAtEitherLimitButIgnoresIsolatedPeaks()
	{
		for (short peak : new short[]{Short.MIN_VALUE, Short.MAX_VALUE})
		{
			byte[] pcm = new byte[30 * Microphone.BYTES];
			Arrays.fill(pcm, (byte) 16);
			ShortBuffer samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
			samples.put(15, peak).put(17, peak).put(19, peak);
			assertEquals("Mic level OK", MicrophoneCheck.diagnose(pcm));
			samples.put(18, peak);
			assertTrue(Microphone.dbfs(pcm) < -10);
			assertEquals("Mic too loud", MicrophoneCheck.diagnose(pcm));
		}
	}

	@Test
	public void stoppingDuringPlaybackClosesOutputAndNeverRestartsInput() throws Exception
	{
		TargetDataLine line = mock(TargetDataLine.class);
		when(line.isOpen()).thenReturn(true);
		when(line.available()).thenReturn(Microphone.BYTES);
		when(line.read(any(), anyInt(), anyInt())).thenAnswer(call -> {
			Thread.sleep(2);
			return Microphone.BYTES;
		});
		Microphone mic = new Microphone(System::nanoTime, () -> line);
		SourceDataLine speaker = mock(SourceDataLine.class);
		MicrophoneCheck check = new MicrophoneCheck(() -> speaker);
		check.start(mic);
		verify(speaker, timeout(2000)).start();
		check.cancel();
		await(check);
		verify(speaker).flush();
		verify(speaker).close();
		assertEquals("", check.message());
		assertNull(check.advice());
		assertEquals(Microphone.Status.OFF, mic.status());
		assertNull(mic.poll());
	}

	@Test
	public void cancellingWhileTheDeviceOpensDiscardsTheCheck() throws Exception
	{
		TargetDataLine line = mock(TargetDataLine.class);
		CountDownLatch opening = new CountDownLatch(1), proceed = new CountDownLatch(1);
		doAnswer(call -> {
			opening.countDown();
			proceed.await(3, TimeUnit.SECONDS);
			return null;
		}).when(line).open(any(), anyInt());
		Microphone mic = new Microphone(System::nanoTime, () -> line);
		MicrophoneCheck.Output output = mock(MicrophoneCheck.Output.class);
		MicrophoneCheck check = new MicrophoneCheck(output);
		check.start(mic);
		assertTrue(opening.await(2, TimeUnit.SECONDS));
		check.cancel();
		proceed.countDown();
		await(check);
		verify(line, timeout(2000)).close();
		verify(line, never()).start();
		verifyNoInteractions(output);
		assertEquals("", check.message());
		assertEquals(Microphone.Status.OFF, mic.status());
	}

	@Test
	public void permissionDenialDoesNotStartPlaybackOrRetry() throws Exception
	{
		Microphone mic = new Microphone(System::nanoTime, () -> { throw new SecurityException(); });
		MicrophoneCheck.Output output = mock(MicrophoneCheck.Output.class);
		MicrophoneCheck check = new MicrophoneCheck(output);
		check.start(mic);
		await(check);
		assertEquals("Mic permission denied", check.message());
		assertEquals(Microphone.Status.OFF, mic.status());
		verifyNoInteractions(output);
	}

	@Test
	public void aCorruptChoiceRequiresAnExplicitSelectionAndChoiceRoundTripsLocally() throws Exception
	{
		Filepath folder = mock(Filepath.class);
		Filepath file = mock(Filepath.class);
		Filepath draft = mock(Filepath.class);
		when(folder.joinSegment(MicrophoneChoice.FILE)).thenReturn(file);
		when(folder.joinSegment(MicrophoneChoice.FILE + ".draft")).thenReturn(draft);
		when(file.isFile()).thenReturn(true);
		when(file.openInputStream()).thenReturn(new ByteArrayInputStream(new byte[]{0, 8, 1}));
		Microphone mic = new Microphone(System::nanoTime, () -> { throw new AssertionError(); });
		MicrophoneChoice choice = new MicrophoneChoice();
		choice.read(folder, mic);
		assertTrue(choice.blocked());
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		when(draft.openOutputStream()).thenReturn(bytes);
		choice.select(mic, "Streamer Ω|usb");
		choice.save(folder, mic);
		assertFalse(choice.blocked());
		assertEquals("", choice.error());
		mic.select("");
		when(file.openInputStream()).thenReturn(new ByteArrayInputStream(bytes.toByteArray()));
		new MicrophoneChoice().read(folder, mic);
		assertEquals("Streamer Ω|usb", mic.selected());
		assertEquals("Streamer Ω", mic.selectedName());
		assertEquals(Microphone.Status.OFF, mic.status());
	}
}
