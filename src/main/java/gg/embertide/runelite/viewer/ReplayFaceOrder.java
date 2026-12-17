package gg.embertide.runelite.viewer;

import java.util.Arrays;

/** RuneScape's twelve priority lists, with the last two interleaved by distance. Worker scratch only. */
final class ReplayFaceOrder
{
	private static final int INDEX_BITS = 17; // ReplayMesh accepts at most 100,000 faces.
	private static final int INDEX_MASK = (1 << INDEX_BITS) - 1;
	private static final int GROUP_BITS = INDEX_BITS + 32;
	private long[] sorted = new long[0];
	private int[] order = new int[0];
	private final int[] counts = new int[12];
	private final double[] sums = new double[12];

	int face(int index) { return order[index]; }

	int prepare(ReplayMesh mesh, float[][] projected)
	{
		if (order.length < mesh.faceCount())
		{
			order = new int[mesh.faceCount()];
			sorted = new long[order.length];
		}
		Arrays.fill(counts, 0);
		Arrays.fill(sums, 0);
		int size = 0;
		for (int i = 0; i < mesh.faceCount(); i++)
		{
			float[] a = projected[mesh.a(i)], b = projected[mesh.b(i)], c = projected[mesh.c(i)];
			if (a[2] == 0 && b[2] == 0 && c[2] == 0) continue;
			if (a[2] > 0 && b[2] > 0 && c[2] > 0 && ReplayRaster.determinant(a, b, c) >= 0) continue;
			int priority = mesh.priority(i);
			float z = Math.max(0, (a[5] + b[5] + c[5]) / 3);
			counts[priority]++;
			sums[priority] += z;
			// Group first, then far to near, preserving face index at equal depth.
			long farFirst = Integer.MAX_VALUE - Float.floatToIntBits(z);
			sorted[size++] = ((long) priority << GROUP_BITS) | (farFirst << INDEX_BITS) | i;
		}
		Arrays.sort(sorted, 0, size);
		int late = size - counts[10] - counts[11], normal = 0, out = 0;
		for (int group = 0; group < 10; group++)
		{
			if (group == 0 || group == 3 || group == 5)
			{
				double threshold = group == 0 ? average(1, 2) : group == 3 ? average(3, 4) : average(6, 8);
				while (late < size && distance(sorted[late]) > threshold)
				{
					order[out++] = (int) sorted[late++] & INDEX_MASK;
				}
			}
			for (int n = 0; n < counts[group]; n++) order[out++] = (int) sorted[normal++] & INDEX_MASK;
		}
		while (late < size) order[out++] = (int) sorted[late++] & INDEX_MASK;
		return size;
	}

	private double average(int p, int q)
	{
		int count = counts[p] + counts[q];
		return count == 0 ? 0 : (sums[p] + sums[q]) / count;
	}

	private static float distance(long key)
	{
		return Float.intBitsToFloat(Integer.MAX_VALUE - (int) (key >>> INDEX_BITS));
	}
}
