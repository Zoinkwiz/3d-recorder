package gg.embertide.runelite;

/**
 * Pace only the crowd's extra positions between game ticks. Every actor keeps its game-tick poses.
 * Count actual changes, so even a very large stationary crowd can move in bursts at full resolution.
 */
final class ClipMotion
{
	private double until;
	private double previous = -1;
	private double credit;

	void cover(double endS)
	{
		until = Math.min(ClipBuffers.MAX_CLIP_S, endS);
	}

	int allowance(double now, int used, boolean boats)
	{
		// Leave space for the player and boats at 50 Hz, even if a trigger extends the clip.
		int perTick = 1 + (boats ? OsrsCapture.MAX_BOATS : 0);
		int reserve = perTick * (int) Math.ceil(50 * (ClipBuffers.MAX_CLIP_S - now + 1));
		int left = Math.max(0, OsrsCapture.MAX_MOTION - used - reserve);
		double rate = left / Math.max(1, until - now);
		// Always take the opening scene. Keep fractional samples between ticks, with a small
		// allowance for scheduling jitter, but never spend a long idle spell on a single tick.
		if (previous < 0) { credit = OsrsCapture.TRACKED_PER_TICK; }
		else { credit = Math.min(Math.max(1, rate * 0.04), credit + Math.max(0, now - previous) * rate); }
		previous = now;
		return Math.min(left, (int) credit);
	}

	void sampled(int changed)
	{
		credit -= changed;
	}
}
