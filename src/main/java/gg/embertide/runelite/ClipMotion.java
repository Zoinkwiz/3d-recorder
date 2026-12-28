package gg.embertide.runelite;

import static java.lang.Math.*;

// Share the crowd budget across checkpoints. Reserve the local player and boat updates first.
final class ClipMotion {
	private double until;
	private double previous = -1;
	private double credit;
	private double crowdPerSecond = Double.POSITIVE_INFINITY;

	void coverHistory(int seconds, int budget, int actors) {
		cover(ClipBuffers.MAX_CLIP_S);

		crowdPerSecond = max(50, (double) budget/seconds - 50 - 2*(actors + 1));
	}

	void cover(double endS) { until = min(ClipBuffers.MAX_CLIP_S, endS); }

	int allowance(double now, int used, boolean boats) {
		int perTick = 1 + (boats ? OsrsCapture.MAX_BOATS : 0);
		int reserve = perTick*(int) ceil(50*(ClipBuffers.MAX_CLIP_S - now + 1));
		int left = max(0, OsrsCapture.MAX_MOTION - used - reserve);
		double rate = min(crowdPerSecond, left/max(1, until - now));

		// Carry fractional credit between ticks and cap bursts after a stall.
		if (previous < 0) { credit = OsrsCapture.TRACKED_PER_TICK; }
		else { credit = min(max(1, rate*0.04), credit + max(0, now - previous)*rate); }
		previous = now;
		return min(left, (int) credit);
	}

	void sampled(int changed) { credit -= changed; }
}
