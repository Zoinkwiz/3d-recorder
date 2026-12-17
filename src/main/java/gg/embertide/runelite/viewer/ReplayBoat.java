package gg.embertide.runelite.viewer;

import gg.embertide.runelite.GroundRows;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** One lifetime of a Sailing world view. Its origin is the centre of its own scene. */
final class ReplayBoat implements Recording.Timed, GroundRows.Sink
{
	private static final double MAX_GAP = 1.2;
	final double start;
	double until = Double.POSITIVE_INFINITY;
	final int width, length;
	final List<Look> looks = new ArrayList<>();
	final List<Pose> poses = new ArrayList<>();
	final ReplayFloor floor = new ReplayFloor();
	private final int[][] heights = new int[4][];
	private final List<Terrain.Tile> tiles = new ArrayList<>();
	private int deck = -1;

	ReplayBoat(double start, int width, int length)
	{
		this.start = start;
		this.width = width;
		this.length = length;
	}

	public double time() { return start; }

	@Override
	public void tile(int plane, int x, int y, int[] entry)
	{
		if (entry == null) return;
		if (plane > 0 && (deck < 0 || plane < deck)) deck = plane;
		tiles.add(new Terrain.Tile(x, y, plane, entry, new double[4], true));
	}

	@Override
	public void corner(int plane, int x, int y, int height)
	{
		if (heights[plane] == null) heights[plane] = new int[(width + 1) * (length + 1)];
		heights[plane][x * (length + 1) + y] = -height;
	}

	@Override
	public void bridge(int x, int y) { /* Deck objects and floors use physical planes. */ }

	/** Called once on the reader thread after all the bands of corner heights have arrived. */
	void finish() throws IOException
	{
		for (Terrain.Tile tile : tiles)
		{
			int x = tile.x, y = tile.y, p = tile.plane;
			tile.heights[0] = height(x, y, p);
			tile.heights[1] = height(x + 1, y, p);
			tile.heights[2] = height(x + 1, y + 1, p);
			tile.heights[3] = height(x, y + 1, p);
			floor.add(tile);
			if (floor.triangles.size() > 16_384) throw new IOException("Deck geometry exceeds the replay budget.");
		}
		tiles.clear();
	}

	private double height(double x, double y, int plane)
	{
		int[] h = heights[plane];
		if (h == null) return 0;
		x = Math.max(0, Math.min(width, x));
		y = Math.max(0, Math.min(length, y));
		int ix = Math.min((int) x, width - 1), iy = Math.min((int) y, length - 1);
		int a = ix * (length + 1) + iy, b = a + length + 1;
		double fx = x - ix, fy = y - iy;
		return (h[a] * (1 - fx) + h[b] * fx) * (1 - fy) + (h[a + 1] * (1 - fx) + h[b + 1] * fx) * fy;
	}

	static final class Look implements Recording.Timed
	{
		final double t;
		final List<Recording.Scenery> objects = new ArrayList<>();
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX, maxY;

		Look(double t) { this.t = t; }
		public double time() { return t; }

		void add(Recording.Scenery object)
		{
			objects.add(object);
			minX = Math.min(minX, object.x);
			minY = Math.min(minY, object.y);
			maxX = Math.max(maxX, object.x + 1);
			maxY = Math.max(maxY, object.y + 1);
		}
	}

	static final class Pose implements Recording.Timed
	{
		final double t, x, y, heading;
		final int plane;

		Pose(double t, double x, double y, int plane, double heading)
		{
			this.t = t;
			this.x = x;
			this.y = y;
			this.plane = plane;
			this.heading = heading;
		}

		public double time() { return t; }
	}

	Pose pose(double time)
	{
		if (time < start || time >= until || poses.isEmpty()) return null;
		int index = Recording.floor(poses, time);
		// The first motion row can be one client cycle after the opening scene.
		if (index < 0) return poses.get(0).t - time <= MAX_GAP ? poses.get(0) : null;
		Pose a = poses.get(index);
		if (index + 1 == poses.size()) return a;
		Pose b = poses.get(index + 1);
		// Stationary boats send no motion. Hold the last placement through long gaps.
		if (b.plane != a.plane || b.t - a.t > MAX_GAP) return a;
		double f = (time - a.t) / (b.t - a.t);
		double turn = Math.IEEEremainder(b.heading - a.heading, 2 * Math.PI);
		return new Pose(time, a.x + f * (b.x - a.x), a.y + f * (b.y - a.y), a.plane, a.heading + turn * f);
	}

	/** The same rigid transform places painted tiles, hull parts and the people standing on them. */
	final class Placement
	{
		final Look look;
		final Pose pose;
		final double sin, cos, base;
		final int yaw;

		Placement(Look look, Pose pose, double sea)
		{
			this.look = look;
			this.pose = pose;
			sin = Math.sin(pose.heading);
			cos = Math.cos(pose.heading);
			base = sea - height(width * .5, length * .5, 0);
			yaw = (int) Math.round(-pose.heading / ReplayRaster.ANGLE) & 2047;
		}

		ReplayFloor floor() { return floor; }
		double x(double x, double y) { return pose.x + cos * (x - width * .5) - sin * (y - length * .5); }
		double y(double x, double y) { return pose.y + sin * (x - width * .5) + cos * (y - length * .5); }
		double elevation(double x, double y, int plane) { return base + height(x, y, plane); }

		double deckHeight(double mapX, double mapY)
		{
			if (deck < 0) return Double.NaN;
			double dx = mapX - pose.x, dy = mapY - pose.y;
			double x = width * .5 + cos * dx + sin * dy, y = length * .5 - sin * dx + cos * dy;
			// The painted patch is smaller than the playable deck. The hull forms the rest.
			if (x < look.minX || y < look.minY || x >= look.maxX || y >= look.maxY) return Double.NaN;
			return elevation(x, y, deck);
		}
	}
}
