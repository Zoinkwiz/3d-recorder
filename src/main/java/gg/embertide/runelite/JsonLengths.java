package gg.embertide.runelite;

// Decimal widths in compact Gson arrays. Count without building the JSON text.
public final class JsonLengths {
	private JsonLengths() {}

	public static int digits(int n) {
		if (n == Integer.MIN_VALUE) return 11;
		int count = n < 0 ? 2 : 1;
		for (n = Math.abs(n); n >= 10; n /= 10) count++;
		return count;
	}

	public static int coordinateLength(int milli) {
		// All nonzero int thousandths are in the decimal range of Double.toString.
		return (milli < 0 ? 1 : 0) + digits(Math.abs(milli / 1000)) + 2
			+ (milli % 10 != 0 ? 2 : milli % 100 != 0 ? 1 : 0);
	}
}
