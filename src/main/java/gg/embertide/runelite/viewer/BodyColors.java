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
	private static final int[][] PRIMARY=ViewerData.numbers("primary");
	private static final short[] ACCENT_SOURCES={-10304, 9104};
	private static final int[][] ACCENTS=ViewerData.numbers("accents");

	static void apply(ModelData data, int[] colors){
		for(int i=0; i < Math.min(colors.length,PRIMARY.length); i++){
			int index=colors[i];
			if(index<0) continue;
			var base=PRIMARY[i];
			if(index < base.length) data.recolor((short)base[0],(short)base[index]);
			if(i < ACCENTS.length && index < ACCENTS[i].length) data.recolor(ACCENT_SOURCES[i], (short)ACCENTS[i][index]);
		}
	}
}
