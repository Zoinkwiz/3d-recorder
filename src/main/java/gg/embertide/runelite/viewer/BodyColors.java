/*
 * BSD 2-Clause License
 *
 * Copyright (c) 2023, ScreteMonge
 *
 * Full terms and disclaimer in package-info.java and THIRD-PARTY-NOTICES.md.
 */
package gg.embertide.runelite.viewer;

import net.runelite.api.ModelData;

/** OSRS body palettes, from Creator's Kit (ScreteMonge), BSD-2-Clause. */
final class BodyColors {
	// The first choice in each primary palette is also the source colour.
	private static final short[][] PRIMARY = ViewerData.read("primary", short[][].class);
	private static final short[] ACCENT_SOURCES = {-10304, 9104};
	private static final short[][] ACCENTS = ViewerData.read("accents", short[][].class);

	static void apply(ModelData data, int[] colors) {
		for (int i = 0; i < Math.min(colors.length, PRIMARY.length); i++) {
			int index = colors[i];
			if (index < 0) continue;
			var base = PRIMARY[i];
			if (index < base.length) data.recolor(base[0], base[index]);
			if (i < ACCENTS.length && index < ACCENTS[i].length) data.recolor(ACCENT_SOURCES[i], ACCENTS[i][index]);
		}
	}
}
