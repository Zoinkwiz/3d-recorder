/*
 * BSD 2-Clause License
 *
 * Copyright (c) 2016-2017, Adam <Adam@sigterm.info>
 * All rights reserved.
 *
 * The opcode layout below follows RuneLite's cache definition loaders
 * (net.runelite.cache.definitions.loaders), which carry this notice.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
 * FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package gg.embertide.runelite.viewer;

import static java.lang.Math.*;

/**
 * Object, NPC, item, body-kit, underlay and overlay definitions decoded from config bytes the running client hands over through
 * Client.getIndexConfig(). The API's compositions omit the model ids, recolours and transforms a model needs.
 * Opcodes follow RuneLite's cache loaders (BSD-2, notice above); an unknown opcode fails the
 * definition rather than misreading the rest.
 */
final class Definitions {
	static final int UNDERLAY = 1, KIT = 3, OVERLAY = 4, OBJECT = 6, NPC = 9, ITEM = 10, SPOT = 13;

	private Definitions() { }

	static abstract class ModelDef {
		short[] recolorFrom, recolorTo, retextureFrom, retextureTo;
		int fullRecolor = -1;
	}

	static final class ObjectDef extends ModelDef {
		int[] models, types;
		boolean impostors, rotated, contoured;
		int sizeX = 1, sizeY = 1, animation = -1, ambient, contrast;
		int scaleX = 128, scaleHeight = 128, scaleY = 128, offsetX, offsetHeight, offsetY;
	}

	static abstract class AnimatedDef extends ModelDef {
		int ambient, contrast, widthScale = 128, heightScale = 128;
	}

	static final class NpcDef extends AnimatedDef {
		int[] models;
		int size = 1;
	}

	static final class SpotDef extends AnimatedDef {
		int model = -1, animation = -1, rotation;
	}

	static final class ItemDef extends ModelDef {
		final int[] maleModels = {-1, -1, -1}, femaleModels = {-1, -1, -1};
		int maleOffset, femaleOffset;
		int[] variants;
		int sizeX = 128, sizeY = 128, sizeZ = 128;
		int variant(int id, int count) {
			if (variants != null && count > 1) {
				for (int i = 0; i < variants.length; i += 2) {
					if (variants[i + 1] > 0 && count >= variants[i + 1]) id = variants[i];
				}
			}
			return id;
		}
	}

	static final class KitDef extends ModelDef {
		int[] models;
	}

	static final class UnderlayDef { int rgb, hue, saturation, lightness, hueMultiplier; }

	static final class OverlayDef {
		static final int HIDDEN_RGB = 0xFF00FF;
		int rgb, texture = -1, secondaryRgb = -1, hue, saturation, lightness;
		boolean hideUnderlay = true;
		boolean hidden() { return texture < 0 && rgb == HIDDEN_RGB; }
	}

	static UnderlayDef underlay(byte[] bytes) {
		var in = new In(bytes);
		var d = new UnderlayDef();
		for (int op = in.u8(); op != 0; op = in.u8()) {
			if (op == 1) { d.rgb = in.u24(); }
			else { throw new IllegalArgumentException("Unknown underlay opcode " + op); }
		}
		double[] hsl = hsl(d.rgb); double l = hsl[2], s = hsl[1];
		d.saturation = clamp((int) (s*256)); d.lightness = clamp((int) (l*256));
		d.hueMultiplier = max(1, (int) ((l > .5 ? 1 - l : l)*s*512));
		d.hue = (int) (d.hueMultiplier*hsl[0]);
		return d;
	}

	static OverlayDef overlay(byte[] bytes) {
		var in = new In(bytes);
		var d = new OverlayDef();
		for (int op = in.u8(); op != 0; op = in.u8()) {
			if (op == 1) d.rgb = in.u24();
			else if (op == 2) d.texture = in.u8();
			else if (op == 5) d.hideUnderlay = false;
			else if (op == 7) d.secondaryRgb = in.u24();
			else throw new IllegalArgumentException("Unknown overlay opcode " + op);
		}
		double[] hsl = hsl(d.rgb);
		d.hue = (int) (256*hsl[0]); d.saturation = clamp((int) (hsl[1]*256)); d.lightness = clamp((int) (hsl[2]*256));
		return d;
	}

	private static double[] hsl(int rgb) {
		double r = (rgb >> 16 & 255)/256.0, g = (rgb >> 8 & 255)/256.0, b = (rgb & 255)/256.0;
		double min = min(r, min(g, b)), max = max(r, max(g, b));
		double h = 0, s = 0, l = (min + max)/2;
		if (min != max) {
			double range = max - min;
			s = range/(l < .5 ? max + min : 2 - max - min);
			if (r == max) h = (g - b)/range;
			else if (g == max) h = 2 + (b - r)/range;
			else h = 4 + (r - g)/range;
		}
		return new double[]{h/6, s, l};
	}
	private static int clamp(int v) { return max(0, min(255, v)); }

	static ObjectDef object(byte[] bytes) {
		var in = new In(bytes);
		var d = new ObjectDef();
		for (int op; (op = in.nextNamed(d, 100, 42)) != 0;) {
			switch (op) {
				case 1: case 5: case 6: case 7:
					int count = in.u8();
					if (count > 0) {
						d.types = op == 1 || op == 6 ? new int[count] : null;
						d.models = in.models(count, op >= 6, d.types);
					}
					break;
				case 14: d.sizeX = in.u8(); break;
				case 15: d.sizeY = in.u8(); break;
				case 17: case 18: case 22: case 23: case 27: case 64: case 73: case 74:
				case 89: case 90: case 94: break;
				case 19: case 28: case 69: case 75: case 81: case 91: case 95: case 96: in.u8(); break;
				case 21: d.contoured = true; break;
				case 24:
					d.animation = in.u16();
					if (d.animation == 0xffff) d.animation = -1;
					break;
				case 29: d.ambient = in.i8(); break;
				case 39: d.contrast = in.i8()*25; break;
				case 61: case 68: case 82: in.u16(); break;
				case 62: d.rotated = true; break;
				case 65: d.scaleX = in.u16(); break;
				case 66: d.scaleHeight = in.u16(); break;
				case 67: d.scaleY = in.u16(); break;
				case 70: d.offsetX = in.u16(); break;
				case 71: d.offsetHeight = in.u16(); break;
				case 72: d.offsetY = in.u16(); break;
				case 77: case 92: case 97: case 98:
					in.transforms(op >= 97 ? 3 : 2, op == 92 || op == 98);
					d.impostors = true;
					break;
				case 78: in.skip(4); break;
				case 79: in.skip(6); in.skip(2*in.u8()); break;
				case 93: in.skip(6); break;
				default: throw new IllegalArgumentException("Unknown object opcode " + op);
			}
		}
		return d;
	}

	static SpotDef spot(byte[] bytes) {
		var in = new In(bytes);
		var d = new SpotDef();
		for (int op; (op = in.next(d)) != 0;) {
			switch (op) {
				case 1: d.model = in.u16(); break;
				case 2: d.animation = in.u16(); break;
				case 3: d.model = in.i32(); break;
				case 4: d.widthScale = in.u16(); break;
				case 5: d.heightScale = in.u16(); break;
				case 6: d.rotation = in.u16(); break;
				case 7: d.ambient = in.u8(); break;
				case 8: d.contrast = in.u8(); break;
				case 10: break;
				default: throw new IllegalArgumentException("Unknown spot animation opcode " + op);
			}
		}
		return d;
	}

	static NpcDef npc(byte[] bytes) {
		var in = new In(bytes);
		var d = new NpcDef();
		for (int op; (op = in.nextNamed(d, 251, 42)) != 0;) {
			switch (op) {
				case 1: case 61: d.models = in.models(in.u8(), op == 61, null); break;
				case 12: d.size = max(1, in.u8()); break;
				case 13: case 14: case 15: case 16: case 18: case 74: case 75: case 76: case 77:
				case 78: case 79: case 95: case 103: case 114: case 116: case 124: case 126: case 146:
					in.u16();
					break;
				case 17: case 115: case 117: in.skip(8); break;
				case 60: case 62: in.skip(in.u8()*(op == 60 ? 2 : 4)); break;
				case 93: case 99: case 107: case 109: case 111: case 122: case 123:
				case 129: case 130: case 145: case 147: break;
				case 97: d.widthScale = in.u16(); break;
				case 98: d.heightScale = in.u16(); break;
				case 100: d.ambient = in.i8(); break;
				case 101: d.contrast = in.i8(); break;
				case 102:
					for (int bits = in.u8(); bits != 0; bits >>= 1) {
						if ((bits & 1) != 0) { in.bigSmart2(); in.u16SmartMinusOne(); }
					}
					break;
				case 106: case 118: in.transforms(2, op == 118); break;
				default: throw new IllegalArgumentException("Unknown NPC opcode " + op);
			}
		}
		return d;
	}

	static ItemDef item(byte[] bytes) {
		var in = new In(bytes);
		var d = new ItemDef();
		for (int op; (op = in.nextNamed(d, 200, 99)) != 0;) {
			if (op >= 100 && op < 110) {
				if (d.variants == null) d.variants = new int[20];
				int i = (op - 100)*2;
				d.variants[i] = in.u16();
				d.variants[i + 1] = in.u16();
				continue;
			}
			switch (op) {
				case 1: case 4: case 5: case 6: case 7: case 8: case 75: case 90: case 91: case 92:
				case 93: case 94: case 95: case 97: case 98: case 139: case 140: case 148: case 149:
					in.u16();
					break;
				case 3: case 9: case 35: case 36: case 37: case 38: case 39: in.string(); break;
				case 11: case 15: case 16: case 65: case 160: case 251: break;
				case 12: case 44: case 51: case 52: case 53: case 54: in.i32(); break;
				case 13: case 14: case 27: case 42: case 113: case 114: case 115: in.u8(); break;
				case 23: case 45: d.maleModels[0] = in.model(op != 23); d.maleOffset = in.u8(); break;
				case 24: case 46: d.maleModels[1] = in.model(op != 24); break;
				case 25: case 48: d.femaleModels[0] = in.model(op != 25); d.femaleOffset = in.u8(); break;
				case 26: case 49: d.femaleModels[1] = in.model(op != 26); break;
				case 43:
					in.u8();
					while (in.u8() != 0) in.string();
					break;
				case 47: case 78: d.maleModels[2] = in.model(op != 78); break;
				case 50: case 79: d.femaleModels[2] = in.model(op != 79); break;
				case 110: d.sizeX = in.u16(); break;
				case 111: d.sizeY = in.u16(); break;
				case 112: d.sizeZ = in.u16(); break;
				case 161: in.skip(2*in.u16()); break;
				default: throw new IllegalArgumentException("Unknown item opcode " + op);
			}
		}
		return d;
	}

	static KitDef kit(byte[] bytes) {
		var in = new In(bytes);
		var d = new KitDef();
		for (int op; (op = in.next(d)) != 0;) {
			if (op == 1) in.u8();
			else if (op == 2 || op == 5) d.models = in.models(in.u8(), op == 5, null);
			else if (op >= 60 && op < 80) in.skip(op < 70 ? 2 : 4);
			else if (op != 3) throw new IllegalArgumentException("Unknown kit opcode " + op);
		}
		return d;
	}

	private static final class In {
		private final byte[] b;
		private int i;

		In(byte[] b) { this.b = b; }

		// Items, NPCs and objects also carry a name, actions and optional parameters.
		int nextNamed(ModelDef d, int firstAction, int fullRecolor) {
			for (;;) {
				int op = next(d);
				if (op == 2 || op >= 30 && op <= 34) string();
				else if (op == 249) params();
				else if (op == fullRecolor) d.fullRecolor = (short) u16();
				else if (op >= firstAction && op < firstAction + 3) action(op - firstAction);
				else return op;
			}
		}

		// All five model formats use the same recolour and retexture opcodes.
		int next(ModelDef d) {
			int op;
			while ((op = u8()) == 40 || op == 41) {
				int count = u8();
				short[] from = new short[count], to = new short[count];
				for (int j = 0; j < count; j++) {
					from[j] = (short) u16();
					to[j] = (short) u16();
				}
				if (op == 40) { d.recolorFrom = from; d.recolorTo = to; }
				else { d.retextureFrom = from; d.retextureTo = to; }
			}
			return op;
		}

		int model(boolean wide) { return wide ? i32() : u16(); }

		int[] models(int count, boolean wide, int[] types) {
			int[] ids = new int[count];
			for (int j = 0; j < count; j++) {
				ids[j] = model(wide);
				if (types != null) types[j] = u8();
			}
			return ids;
		}

		void skip(int n) {
			if (n > b.length - i) throw new IllegalArgumentException("Truncated definition");
			i += n;
		}

		void transforms(int width, boolean fallback) {
			skip(4); // varbit and varp
			if (fallback) skip(width);
			skip((u8() + 1)*width);
		}

		void action(int kind) {
			skip(kind == 0 ? 2 : kind == 1 ? 13 : 15);
			string();
		}

		int u8() { if (i >= b.length) { throw new IllegalArgumentException("Truncated definition"); } return b[i++] & 255; }
		int i8() { return (byte) u8(); }
		int u16() { return u8() << 8 | u8(); }
		int u24() { return u8() << 16 | u16(); }
		int i32() { return u16() << 16 | u16(); }
		void string() { int start = i; while (u8() != 0) { if (i - start > 4096) { throw new IllegalArgumentException("Overlong string"); } } }
		void bigSmart2() { if (i < b.length && b[i] < 0) { i32(); } else { u16(); } }
		void u16SmartMinusOne() { if (u8() >= 128) { u8(); } }
		void params() {
			int n = u8();
			for (int k = 0; k < n; k++) {
				int type = u8(); skip(3);
				if (type == 1) string();
				else skip(type == 2 ? 8 : 4);
			}
		}
	}
}
