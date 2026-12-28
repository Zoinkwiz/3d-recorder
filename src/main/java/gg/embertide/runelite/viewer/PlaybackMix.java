package gg.embertide.runelite.viewer;

import static java.lang.Math.*;

final class PlaybackMix {
	static final PlaybackMix DEFAULT = new PlaybackMix(100, 100, 0);
	static final int MAX_DELAY_MS = 1000;
	final int effects, voice, delayMs;

	PlaybackMix(int effects, int voice, int delayMs) {
		this.effects = max(0, min(100, effects));
		this.voice = max(0, min(100, voice));
		this.delayMs = max(-MAX_DELAY_MS, min(MAX_DELAY_MS, delayMs));
	}
}
