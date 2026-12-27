package gg.embertide.runelite;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Arrays;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineUnavailableException;

/** A short, memory-only mic check. Owns the input queue until the output line has closed. */
final class MicrophoneCheck
{
	interface Output { Clip line() throws LineUnavailableException; }

	private static final String SILENT = "No mic signal";
	private static final String LOW = "Mic too quiet";
	private static final String HIGH = "Mic too loud";
	private static final String OK = "Mic level OK";

	private final Output output;
	private volatile Thread worker;
	private volatile String message = "";
	private volatile boolean cancelled;
	private Microphone input;

	MicrophoneCheck() { this(AudioSystem::getClip); }
	MicrophoneCheck(Output output) { this.output = output; }

	boolean active() { return worker != null; }
	String message() { return message; }

	String advice()
	{
		switch (message)
		{
			case SILENT: return "<html>Check that the mic is unmuted<br>and the right input is selected.</html>";
			case LOW: return "<html>Move closer to the mic or raise<br>the input volume and try again.</html>";
			case HIGH: return "<html>Your voice may sound distorted.<br>Lower the input volume or move<br>away from the mic and try again.</html>";
			case OK: return "<html>The level looks good. If your voice<br>sounds muffled, test another input<br>with the same headphones.</html>";
			default: return null;
		}
	}

	/** Called on the client thread, between drains of the recording queue. */
	synchronized void start(Microphone mic)
	{
		if (active()) { return; }
		input = mic;
		cancelled = false;
		message = "Connecting…";
		worker = new Thread(this::run, "Embertide microphone check");
		worker.setDaemon(true);
		input.enable(false);
		input.enable(true);
		worker.start();
	}

	synchronized void cancel()
	{
		message = "";
		if (!active()) { return; }
		cancelled = true;
		input.enable(false);
		worker.interrupt();
	}

	private void run()
	{
		byte[] pcm = new byte[30 * Microphone.BYTES];
		String result = "Test interrupted";
		try
		{
			result = check(pcm);
		}
		catch (InterruptedException cancelled) { /* Stopped or panel closed. */ }
		catch (LineUnavailableException | RuntimeException failed) { result = "Can't play test audio"; }
		finally
		{
			Arrays.fill(pcm, (byte) 0);
			synchronized (this)
			{
				input.enable(false);
				input = null;
				message = cancelled ? "" : result;
				worker = null;
			}
		}
	}

	private String check(byte[] pcm) throws InterruptedException, LineUnavailableException
	{
		long start = System.nanoTime();
		int used = 0;
		while (used < pcm.length && !cancelled)
		{
			Microphone.Status status = input.status();
			if (status == Microphone.Status.DENIED) { return "Mic permission denied"; }
			if (status == Microphone.Status.UNAVAILABLE || status == Microphone.Status.RETRYING
				|| System.nanoTime() - start > 15_000_000_000L) { return "Mic unavailable"; }
			if (input.listening()) { message = "Speak now · " + (3 - used / (10 * Microphone.BYTES)) + " s"; }
			Microphone.Block block = input.poll();
			if (block == null) { Thread.sleep(10); continue; }
			used += block.copyTo(pcm, used);
		}
		// Drop unread input before switching on the speakers. Normal capture resumes on a later tick.
		input.enable(false);
		if (cancelled) { return ""; }
		message = "Playing test…";
		try (Clip clip = output.line())
		{
			clip.open(Microphone.FORMAT, pcm, 0, used);
			if (cancelled) { return ""; }
			clip.start();
			long playback = System.nanoTime();
			while (!cancelled && clip.getFramePosition() < used / 2)
			{
				if (System.nanoTime() - playback > 5_000_000_000L) { return "Check audio output"; }
				Thread.sleep(20);
			}
		}
		Thread.sleep(150);
		return diagnose(pcm);
	}

	/** The average level can miss brief clipping. Look for three consecutive samples at the same limit. */
	static String diagnose(byte[] pcm)
	{
		ShortBuffer samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
		boolean signal = false;
		int previous = 0, run = 0;
		while (samples.hasRemaining())
		{
			int value = samples.get();
			if (value != 0) { signal = true; }
			if (value == Short.MIN_VALUE || value == Short.MAX_VALUE)
			{
				run = value == previous ? run + 1 : 1;
				if (run >= 3) { return HIGH; }
			}
			previous = value;
		}
		if (!signal) { return SILENT; }
		double db = Microphone.dbfs(pcm);
		if (db < -45) { return LOW; }
		return db > -3 ? HIGH : OK;
	}
}
