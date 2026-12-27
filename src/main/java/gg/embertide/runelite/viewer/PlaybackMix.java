package gg.embertide.runelite.viewer;

/** A Watch tab snapshot. These levels and timing never change the file or the playback clock. */
final class PlaybackMix
{
	static final PlaybackMix DEFAULT = new PlaybackMix(100, 100, 0);
	static final int MAX_DELAY_MS = 1000;
	final int effects, voice, delayMs;

	PlaybackMix(int effects, int voice, int delayMs)
	{
		this.effects = Math.max(0, Math.min(100, effects));
		this.voice = Math.max(0, Math.min(100, voice));
		this.delayMs = Math.max(-MAX_DELAY_MS, Math.min(MAX_DELAY_MS, delayMs));
	}
}
