package gg.embertide.runelite.viewer;

import net.runelite.api.Animation;
import net.runelite.api.Client;

/** Which animation frame a moment of a recording shows. The recording supplies the clock, not the game. */
final class ReplayAnimation
{
	private ReplayAnimation()
	{
	}

	static Animation load(Client client, int id)
	{
		if (id < 0 || id > 1_000_000)
		{
			return null;
		}
		try
		{
			return client.loadAnimation(id);
		}
		catch (RuntimeException ignored)
		{
			return null;
		}
	}

	static int frameAt(Animation animation, int recordedFrame, double elapsed)
	{
		return frameAt(animation, recordedFrame, elapsed, true);
	}

	/** Spot animations finish once, even when the next recorded tick clearing one is late. */
	static int spotFrameAt(Animation animation, double elapsed)
	{
		return frameAt(animation, 0, elapsed, false);
	}

	private static int frameAt(Animation animation, int recordedFrame, double elapsed, boolean repeat)
	{
		if (animation == null || animation.getDuration() <= 0)
		{
			return 0;
		}
		// Quantize replay seconds to client ticks. The tiny tolerance avoids losing a
		// tick through floating-point subtraction at exact 20 ms sample boundaries.
		long ticks = Double.isFinite(elapsed) ? (long) Math.min(1_000_000_000_000L, Math.max(0, elapsed * 50 + 1e-7)) : 0;
		if (animation.isMayaAnim())
		{
			int duration = animation.getDuration();
			long frame = Math.max(0, Math.min(duration - 1, recordedFrame)) + ticks;
			if (!repeat && frame >= duration) return -1;
			int loop = loopStart(duration, animation.getFrameStep());
			return frame < duration ? (int) frame : loop + (int) ((frame - duration) % (duration - loop));
		}
		int[] lengths = animation.getFrameLengths();
		if (lengths == null || lengths.length == 0)
		{
			return 0;
		}
		int start = Math.max(0, Math.min(lengths.length - 1, recordedFrame));
		int loop = loopStart(lengths.length, animation.getFrameStep());
		long firstTicks = 0, loopTicks = 0;
		for (int i = 0; i < lengths.length; i++)
		{
			if (lengths[i] <= 0)
			{
				return 0;
			}
			if (i >= start)
			{
				firstTicks += lengths[i];
			}
			if (i >= loop)
			{
				loopTicks += lengths[i];
			}
		}
		// Classic duration counts keyframes, not ticks. Only the sequence's
		// loop suffix repeats, and RuneLite advances when elapsed > frame length.
		if (ticks > firstTicks)
		{
			if (!repeat) return -1;
			ticks = 1 + (ticks - firstTicks - 1) % loopTicks;
			start = loop;
		}
		for (int i = start; i < lengths.length; i++)
		{
			if (ticks <= lengths[i])
			{
				return i;
			}
			ticks -= lengths[i];
		}
		return lengths.length - 1;
	}

	private static int loopStart(int frames, int step)
	{
		return step > 0 && step <= frames ? frames - step : 0;
	}
}
