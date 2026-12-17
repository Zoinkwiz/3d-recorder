package gg.embertide.runelite.viewer;

/** Camera relative to the recorded player, in game angle units, tiles and local units. */
final class ReplayCamera
{
	static final ReplayCamera HOME = new ReplayCamera(0, 290, 2300, 0, 0);
	final float yaw, pitch, distance, x, y;

	private ReplayCamera(float yaw, float pitch, float distance, float x, float y)
	{
		this.yaw = yaw;
		this.pitch = pitch;
		this.distance = distance;
		this.x = x;
		this.y = y;
	}

	ReplayCamera drag(float dx, float dy, boolean pan)
	{
		if (!pan)
		{
			return new ReplayCamera((yaw - dx * 3) % 2048, clamp(pitch + dy * 2, 64, 500), distance, x, y);
		}
		float sin = (float) Math.sin(yaw * ReplayRaster.ANGLE), cos = (float) Math.cos(yaw * ReplayRaster.ANGLE);
		float scale = distance / (128 * ReplayRaster.FOCAL);
		float right = -dx * scale, forward = dy * scale / (float) Math.sin(pitch * ReplayRaster.ANGLE);
		return new ReplayCamera(yaw, pitch, distance,
			clamp(x + right * cos - forward * sin, -10, 10), clamp(y + right * sin + forward * cos, -10, 10));
	}

	ReplayCamera zoom(int steps)
	{
		float d = distance * (float) Math.pow(1.14, steps);
		return new ReplayCamera(yaw, pitch, clamp(d, 490, 4800), x, y);
	}

	private static float clamp(float n, float min, float max)
	{
		return Math.max(min, Math.min(max, n));
	}
}
