package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ClipMotionTest
{
	@Test
	public void ordinaryMotionFitsEveryTickAndIdleActorsUseNoCredit()
	{
		ClipMotion motion = new ClipMotion();
		motion.cover(46.2);
		int used = 0;
		for (int tick = 0; tick < 46 * 50; tick++)
		{
			int changed = tick % 5 == 0 ? 0 : 249;
			assertTrue(motion.allowance(tick / 50.0, used, false) >= changed);
			motion.sampled(changed);
			used += 1 + changed;
		}
	}

	@Test
	public void aFullCrowdHasRoomForThePlayerAndAllBoatsEvenAfterAnExtension()
	{
		for (boolean boats : new boolean[]{false, true})
		{
			ClipMotion motion = new ClipMotion();
			motion.cover(46.2);
			int used = 0;
			int primary = 1 + (boats ? OsrsCapture.MAX_BOATS : 0);
			for (int tick = 0; tick < 120 * 50; tick++)
			{
				if (tick == 40 * 50) { motion.cover(120); }
				int count = Math.min(OsrsCapture.TRACKED_PER_TICK, motion.allowance(tick / 50.0, used, boats));
				assertTrue(count > 0);
				motion.sampled(count);
				used += count + primary;
				assertTrue(used <= OsrsCapture.MAX_MOTION);
			}
			assertTrue(used > OsrsCapture.MAX_MOTION * .98);
			assertEquals(0, motion.allowance(120, OsrsCapture.MAX_MOTION, boats));
		}
	}

	@Test
	public void tenMinuteHistorySharesOneMotionBudgetAcrossCheckpoints()
	{
		int actors = 50, total = 0;
		for (int minute = 0; minute < 11; minute++)
		{
			ClipMotion motion = new ClipMotion();
			motion.coverHistory(695, 290_000, actors);
			int used = 0;
			for (int tick = 0; tick < 60 * 50; tick++)
			{
				int count = Math.min(actors, motion.allowance(tick / 50.0, used, false));
				assertTrue(count > 0);
				motion.sampled(count);
				used += 1 + count;
				if (tick % 30 == 0) { total += actors + 1; }
			}
			total += used;
		}
		assertTrue(total <= 290_000);
		assertTrue(total > 220_000);
	}
}
