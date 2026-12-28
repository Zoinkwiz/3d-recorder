package gg.embertide.runelite.viewer;

import static java.lang.Math.*;

final class PlaybackClock {
	private double time, duration;
	private double speed = 1;
	private boolean playing;
	private boolean loop = true;
	private long lastNanos, seekVersion;

	void load(double length, long now) {
		duration = max(0, length);
		time = 0;
		playing = false;
		lastNanos = now;
	}

	void tick(long now) {
		double elapsed = max(0, (now - lastNanos)/1e9);
		lastNanos = now;
		if (!playing || duration == 0) return;
		time += elapsed*speed;
		if (time >= duration) {
			if (loop) {
				time %= duration;
			} else {
				time = duration;
				playing = false;
			}
		}
	}

	void seek(double value, long now) {
		double target = max(0, min(duration, value));
		if (target != time) seekVersion++;
		time = target;
		lastNanos = now;
	}

	void play(boolean value, long now) {
		tick(now);
		if (value && time >= duration) seek(0, now);
		playing = value;
	}

	void speed(double value, long now) {
		tick(now);
		speed = max(.1, min(4, value));
	}

	void loop(boolean value) { loop = value; }
	boolean looping() { return loop; }
	double speed() { return speed; }
	long seekVersion() { return seekVersion; }
	double time() { return time; }
	double duration() { return duration; }
	boolean playing() { return playing; }
}
