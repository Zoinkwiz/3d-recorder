package gg.embertide.runelite.viewer;

import java.util.concurrent.*;
import javax.sound.sampled.*;

// Drive playback from replay time. Flush stale samples on seeks, rate changes and track switches.
final class VoicePlayback {
	private static final AudioFormat FORMAT = new AudioFormat(VoiceTrack.RATE, 16, 1, true, false);
	private static final int AHEAD = VoiceTrack.RATE*60/1000;
	private final byte[] buffer = new byte[AHEAD*2];
	private final ExecutorService worker;
	private final Speakers speakers;
	private boolean queued, active, closed;
	private Position pending;
	private long generation;
	private SourceDataLine line;
	private Position last;
	private double cursor;
	private volatile boolean unavailable;

	interface Speakers { SourceDataLine line() throws LineUnavailableException; }

	private static final class Position {
		final VoiceTrack voice;
		final PlaybackMix mix;
		final double frame, speed;
		final long seek, generation;

		Position(VoiceTrack voice, PlaybackClock clock, PlaybackMix mix, long generation) {
			this.voice = voice;
			this.mix = mix;

			frame = clock.time()*VoiceTrack.RATE - mix.delayMs*(VoiceTrack.RATE/1000);
			speed = clock.speed();
			seek = clock.seekVersion();
			this.generation = generation;
		}
	}

	VoicePlayback() {
		this(Executors.newSingleThreadExecutor(task -> {
			var thread = new Thread(task, "Embertide replay audio");
			thread.setDaemon(true);
			return thread;
		}), () -> AudioSystem.getSourceDataLine(FORMAT));
	}

	VoicePlayback(ExecutorService worker, Speakers speakers) {
		this.worker = worker;
		this.speakers = speakers;
	}

	boolean unavailable() { return unavailable; }

	synchronized void sync(VoiceTrack voice, PlaybackClock clock, PlaybackMix mix) {
		if (closed) return;
		boolean play = mix.voice > 0 && voice != null && !voice.empty() && clock.playing() && clock.duration() > 0;
		if (!play && !active) return;
		active = play;
		if (!play) generation++;
		pending = play ? new Position(voice, clock, mix, generation) : null;
		if (queued) return;
		queued = true;
		worker.execute(this::update);
	}

	synchronized void close() {
		sync(null, null, PlaybackMix.DEFAULT);
		closed = true;
		worker.shutdown();
	}

	private void update() {
		Position now;
		synchronized (this) {
			queued = false;
			now = pending;
			pending = null;
		}
		if (now == null) {
			release();
			unavailable = false;
			last = null;
			return;
		}
		boolean fresh = last == null || last.voice != now.voice || last.generation != now.generation;
		if (unavailable && !fresh) return;
		boolean reset = fresh || now.seek != last.seek || now.speed != last.speed || now.frame < last.frame
			|| now.mix.delayMs != last.mix.delayMs || now.mix.voice != last.mix.voice;
		last = now;
		try {
			if (line == null) {
				line = speakers.line();
				line.open(FORMAT, VoiceTrack.RATE/10*2);
				line.start();
				unavailable = false;
			}
			int buffered = (line.getBufferSize() - line.available())/2;
			double error = (cursor - now.frame)/now.speed - buffered;
			if (reset || buffered == 0 || Math.abs(error) > AHEAD) {
				line.flush();
				cursor = now.frame;
				buffered = 0;
				error = 0;
			}

			synchronized (this) { if (queued || closed) return; }
			int frames = Math.min(AHEAD - buffered, line.available()/2);
			if (frames <= 0) return;

			double correction = Math.abs(error) < 1 ? 0 : Math.max(-.003, Math.min(.003, error/VoiceTrack.RATE));
			double step = now.speed*(1 - correction);
			now.voice.render(buffer, frames, cursor, step, now.speed == 1);
			if (now.mix.voice < 100) {
				for (int i = 0; i < frames*2; i += 2) {
					int sample = (buffer[i] & 255) | (buffer[i + 1] << 8);
					sample = sample*now.mix.voice/100;
					buffer[i] = (byte) sample;
					buffer[i + 1] = (byte) (sample >> 8);
				}
			}
			cursor += line.write(buffer, 0, frames*2)/2*step;
		} catch (LineUnavailableException | RuntimeException e) {
			unavailable = true;
			release();
		}
	}

	private void release() {
		if (line == null) return;
		try { line.flush(); } catch (RuntimeException ignored) { /* Device disconnected. */ }
		try { line.close(); } catch (RuntimeException ignored) { /* Continue replaying without audio. */ }
		line = null;
	}
}
