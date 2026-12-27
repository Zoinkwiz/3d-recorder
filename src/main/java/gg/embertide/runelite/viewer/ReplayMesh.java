/*
 * Adapted from HCW Kill Cam 1.1.2 (see THIRD-PARTY-NOTICES.md).
 * BSD 2-Clause License
 *
 * Copyright (c) 2026, SANDR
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
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 */
package gg.embertide.runelite.viewer;

import java.util.Arrays;
import java.util.function.IntConsumer;
import net.runelite.api.Model;

/** Immutable geometry. RuneLite reuses the result of applyTransformations on the next call. */
final class ReplayMesh
{
	private static final int FACE_FIELDS = 9;
	private static final int[] PALETTE = new int[65536];
	static
	{
		for (int i = 0; i < PALETTE.length; i++) PALETTE[i] = palette(i);
	}

	final float[] vertices;
	private final int[] faces;
	private final float[][][] textureCoordinates;
	final float radius;
	final long bytes;
	private final int[] materials;
	private final byte[] opacity;
	final int lowestPriority;
	final boolean layered;

	static final class Texture
	{
		final int side;
		final int[] pixels;

		private final Texture smaller;
		private final boolean filtered;
		private final int flowX, flowY;
		private final float uOffset, vOffset;

		Texture(int side, int[] pixels)
		{
			this(side, pixels, 0, 0);
		}

		Texture(int side, int[] pixels, int direction, int speed)
		{
			this(side, pixels, false, direction == 2 ? -speed : direction == 4 ? speed : 0,
				direction == 1 ? -speed : direction == 3 ? speed : 0);
		}

		private Texture(int side, int[] pixels, boolean filtered, int dx, int dy)
		{
			this.side = side;
			this.pixels = pixels;
			this.filtered = filtered;
			flowX = dx;
			flowY = dy;
			uOffset = vOffset = 0;
			smaller = side >= 16 && side % 2 == 0 ? new Texture(side / 2, downsample(), true, 0, 0) : null;
		}

		// Only the coordinate offsets vary. A worker may still be sampling the
		// preceding frame, so share the immutable mipmaps and never shift pixels.
		private Texture(Texture source, float u, float v)
		{
			side = source.side;
			pixels = source.pixels;
			filtered = source.filtered;
			flowX = source.flowX;
			flowY = source.flowY;
			uOffset = u;
			vOffset = v;
			smaller = source.smaller == null ? null : new Texture(source.smaller, u, v);
		}

		Texture at(int cycle)
		{
			if (flowX == 0 && flowY == 0) return this;
			return new Texture(this, (cycle * flowX % side) / (float) side, (cycle * flowY % side) / (float) side);
		}

		// Keep coverage across levels. Transparent texels must not darken leaf edges.
		private int[] downsample()
		{
			int[] result = new int[side * side / 4];
			int i = 0;
			for (int y = 0; y < side; y += 2)
			{
				for (int x = 0; x < side; x += 2)
				{
					int weight = 0, r = 0, g = 0, b = 0;
					for (int k = 0; k < 4; k++)
					{
						int pixel = pixels[(y + k / 2) * side + x + (k & 1)];
						int alpha = filtered ? pixel >>> 24 : (pixel & 0xffffff) == 0 ? 0 : 255;
						weight += alpha;
						r += (pixel >> 16 & 255) * alpha;
						g += (pixel >> 8 & 255) * alpha;
						b += (pixel & 255) * alpha;
					}
					if (weight != 0)
						result[i] = (weight + 2) / 4 << 24 | r / weight << 16 | g / weight << 8 | b / weight;
					i++;
				}
			}
			return result;
		}

		Texture forTriangle(float[][] uv, float screenArea)
		{
			float uvArea = (uv[1][0] - uv[0][0]) * (uv[2][1] - uv[0][1])
					- (uv[1][1] - uv[0][1]) * (uv[2][0] - uv[0][0]);
			float texels = Math.abs(uvArea) * side * side;
			float threshold = 2 * Math.abs(screenArea);
			Texture level = this;
			while (level.smaller != null && texels > threshold)
			{
				level = level.smaller;
				threshold *= 4;
			}
			return level;
		}

		int sample(float u, float v)
		{
			u += uOffset;
			v += vOffset;
			int x = Math.min(side - 1, (int) ((u - Math.floor(u)) * side));
			int y = Math.min(side - 1, (int) ((v - Math.floor(v)) * side));
			int pixel = pixels[y * side + x];
			return filtered && (pixel >>> 24) < 128 ? 0 : pixel & 0xffffff;
		}
	}

	ReplayMesh(Model model, int width, int height)
	{
		this(model, width, height, null);
	}

	ReplayMesh(Model model, int width, int height, ReplayMesh previous)
	{
		int n = model.getVerticesCount(), count = model.getFaceCount();
		if (n < 0 || n > 65536 || count < 0 || count > 100000) throw new IllegalArgumentException("Invalid mesh size");
		float[] xs = model.getVerticesX(), ys = model.getVerticesY(), zs = model.getVerticesZ();
		vertices = new float[n * 3];
		float r = 0;
		for (int i = 0; i < n; i++)
		{
			float x = vertices[i * 3] = xs[i] * width / 128f;
			float y = vertices[i * 3 + 1] = ys[i] * height / 128f;
			float z = vertices[i * 3 + 2] = zs[i] * width / 128f;
			r = Math.max(r, x * x + y * y + z * z);
		}
		radius = (float) Math.sqrt(r);
		// Poses of one base mesh share indices, shades and UVs. Some sequences animate
		// face opacity as well as vertices. Rebuild the faces whenever that changes.
		byte[] alpha = model.getFaceTransparencies();
		if (previous != null && previous.vertices.length == vertices.length && previous.sameOpacity(alpha, count))
		{
			faces = previous.faces;
			opacity = previous.opacity;
			textureCoordinates = previous.textureCoordinates;
			materials = previous.materials;
			lowestPriority = previous.lowestPriority;
			layered = previous.layered;
			bytes = previous.bytes;
			return;
		}
		opacity = alpha == null ? null : Arrays.copyOf(alpha, count);
		int[] a = model.getFaceIndices1(), b = model.getFaceIndices2(), c = model.getFaceIndices3();
		int[] ca = model.getFaceColors1(), cb = model.getFaceColors2(), cc = model.getFaceColors3();
		byte[] mapping = model.getTextureFaces();
		byte[] priorities = model.getFaceRenderPriorities(), bias = model.getFaceBias();
		int lowest = 11, highest = 0;
		for (int i = 0; i < count; i++)
		{
			lowest = Math.min(lowest, priority(priorities, i));
			highest = Math.max(highest, priority(priorities, i));
		}
		lowestPriority = lowest;
		layered = highest > lowest;
		short[] textures = model.getFaceTextures();
		int[] ta = model.getTexIndices1(), tb = model.getTexIndices2(), tc = model.getTexIndices3();
		int[] visible = new int[count * FACE_FIELDS];
		int length = 0, textured = 0;
		float[][][] uv = null;
		for (int i = 0; i < count; i++)
		{
			int transparency = alpha == null ? 0 : alpha[i] & 255;
			if (cc[i] == -2 || transparency == 255) continue;
			int material = textures == null ? -1 : textures[i];
			if (material >= 0)
			{
				if (uv == null) uv = new float[count][][];
				int t = mapping == null || mapping[i] == -1 ? -1 : mapping[i] & 255;
				boolean mapped = t >= 0 && ta != null && tb != null && tc != null && t < ta.length && t < tb.length && t < tc.length;
				uv[length / FACE_FIELDS] = textureUv(a[i], b[i], c[i], mapped ? ta[t] : a[i], mapped ? tb[t] : b[i], mapped ? tc[t] : c[i]);
				textured++;
			}
			visible[length++] = a[i];
			visible[length++] = b[i];
			visible[length++] = c[i];
			visible[length++] = material;
			visible[length++] = transparency;
			int first = color(ca[i], material);
			visible[length++] = first;
			visible[length++] = cc[i] < 0 ? first : color(cb[i], material);
			visible[length++] = cc[i] < 0 ? first : color(cc[i], material);
			// Priority is relative to the merged body. A uniform priority must not pull
			// a whole figure through a wall. Keep the client's explicit bias as well.
			int nativeBias = bias == null || i >= bias.length ? 0 : bias[i] & 255;
			visible[length++] = (nativeBias << 8) | priority(priorities, i);
		}
		faces = length == visible.length ? visible : Arrays.copyOf(visible, length);
		textureCoordinates = uv;
		materials = materials(textured);
		bytes = 256L + count + vertices.length * 4L + faces.length * 4L + (uv == null ? 0 : uv.length * 8L + textured * 128L);
	}

	private static int priority(byte[] values, int index)
	{
		return values == null || index >= values.length ? 0 : Math.max(0, Math.min(11, values[index]));
	}

	private boolean sameOpacity(byte[] alpha, int count)
	{
		if (alpha == null || opacity == null)
		{
			return alpha == opacity;
		}
		return opacity.length == count && Arrays.equals(alpha, 0, count, opacity, 0, count);
	}

	private int[] materials(int textured)
	{
		if (textured == 0) return null;
		int[] ids = new int[textured];
		int size = 0;
		for (int i = 0; i < faceCount(); i++)
		{
			int id = material(i);
			if (id >= 0) ids[size++] = id;
		}
		return Arrays.stream(ids).distinct().toArray();
	}

	void textures(IntConsumer load)
	{
		if (materials != null) for (int id : materials) load.accept(id);
	}

	int vertexCount() { return vertices.length / 3; }
	int faceCount() { return faces.length / FACE_FIELDS; }
	int a(int face) { return faces[face * FACE_FIELDS]; }
	int b(int face) { return faces[face * FACE_FIELDS + 1]; }
	int c(int face) { return faces[face * FACE_FIELDS + 2]; }
	int material(int face) { return faces[face * FACE_FIELDS + 3]; }
	int transparency(int face) { return faces[face * FACE_FIELDS + 4]; }
	int priority(int face) { return faces[face * FACE_FIELDS + 8] & 255; }
	int bias(int face) { return faces[face * FACE_FIELDS + 8] >>> 8; }
	void colors(int face, int[] out) { System.arraycopy(faces, face * FACE_FIELDS + 5, out, 0, 3); }
	float[][] uv(int face) { return textureCoordinates == null ? null : textureCoordinates[face]; }

	static int color(int value, int material)
	{
		if (material < 0) return paletteColor(value);
		// RuneLite's linear texture lighting maps 7-bit face light to 0..1. Our raster uses 128 as unity.
		return Math.round((value & 127) * (128f / 127f)) * 0x10101;
	}

	private static float dot(float[] a, float[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

	private float[][] textureUv(int a, int b, int c, int p, int q, int s)
	{
		int origin = p * 3, alongU = q * 3, alongV = s * 3;
		float[] u = new float[3], v = new float[3];
		for (int i = 0; i < 3; i++)
		{
			u[i] = vertices[alongU + i] - vertices[origin + i];
			v[i] = vertices[alongV + i] - vertices[origin + i];
		}
		float uu = dot(u, u), vv = dot(v, v), uv = dot(u, v), det = uu * vv - uv * uv;
		if (Math.abs(det) < .001f) return new float[][] {{0, 0}, {1, 0}, {0, 1}};
		float[][] result = new float[3][2];
		float[] d = new float[3];
		int index = 0;
		for (int point : new int[] {a * 3, b * 3, c * 3})
		{
			for (int i = 0; i < 3; i++) d[i] = vertices[point + i] - vertices[origin + i];
			float du = dot(d, u), dv = dot(d, v);
			result[index][0] = (du * vv - dv * uv) / det;
			result[index++][1] = (dv * uu - du * uv) / det;
		}
		return result;
	}

	static int rgb(float r, float g, float b)
	{
		return channel(r) << 16 | channel(g) << 8 | channel(b);
	}

	private static int channel(float value) { return (int) Math.min(255, Math.max(0, value)); }

	static int paletteColor(int hsl) { return PALETTE[hsl & 65535]; }

	private static int palette(int h)
	{
		float hue = ((h >> 10) + .5f) * 6 / 64;
		float saturation = ((h >> 7 & 7) + .5f) / 8;
		float light = (h & 127) / 128f;
		float c = (1 - Math.abs(2 * light - 1)) * saturation;
		float x = c * (1 - Math.abs(hue % 2 - 1)), m = light - c / 2;
		float r = 0, g = 0, b = 0;
		switch ((int) hue)
		{
			case 0: r = c; g = x; break;
			case 1: r = x; g = c; break;
			case 2: g = c; b = x; break;
			case 3: g = x; b = c; break;
			case 4: r = x; b = c; break;
			default: r = c; b = x; break;
		}
		return rgb(255 * (r + m), 255 * (g + m), 255 * (b + m));
	}
}
