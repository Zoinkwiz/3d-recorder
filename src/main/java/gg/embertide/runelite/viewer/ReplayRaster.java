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

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;

/** Perspective projection and depth-tested rendering of local cache assets. */
final class ReplayRaster
{
	static final int WIDTH = 704, HEIGHT = 396;
	static final float ANGLE = (float) Math.PI / 1024;
	static final float FOCAL = 840;
	static final double DEFAULT_BRIGHTNESS = .8;
	private static final float NEAR = 48;
	private static final float HALF_X = WIDTH * .5f / FOCAL, HALF_Y = HEIGHT * .5f / FOCAL;
	private static final float SIDE_X = (float) Math.hypot(1, HALF_X), SIDE_Y = (float) Math.hypot(1, HALF_Y);
	private static final float PRIORITY_STEP = .6f;
	// RuneLite adds bias/128 to clip-space Z, whose numerator is twice the 50-unit near plane.
	private static final float CLIENT_BIAS = 1f / (128 * 100);
	private static final int MAX_TRANSLUCENT_FACES = 16_384;
	private static final float[][] NO_PROJECTED_VERTICES = new float[0][];
	private int[] rgb;
	private final float[] depth = new float[WIDTH * HEIGHT];
	private final ReplayFaceOrder order = new ReplayFaceOrder();
	private final float[] actorDepth = new float[WIDTH * HEIGHT];
	private final int[] touched = new int[WIDTH * HEIGHT];
	private int touchedCount;
	private boolean paintingActor;
	private final int[] palette = new int[256];
	private final int[] faceColors = new int[3];
	private final float[] a = new float[6], b = new float[6], c = new float[6];
	private final TranslucentFace[] translucent = new TranslucentFace[MAX_TRANSLUCENT_FACES];
	private int faceCount;
	private boolean overflow, translucentPass;
	private float[][] projected = NO_PROJECTED_VERTICES;
	private double brightness = Double.NaN;
	private float focusX, focusY, height, sy, cy, sp, cp, distance;

	private static final class TranslucentFace
	{
		final float[] a = new float[3], b = new float[3], c = new float[3];
		final int[] colors = new int[3];
		ReplayMesh.Texture texture;
		float[][] uv;
		int transparency;
		float lift, bias;

		void set(float[] a, float[] b, float[] c, int[] colors, ReplayMesh.Texture texture,
				float[][] uv, int transparency, float lift, float bias)
		{
			System.arraycopy(a, 0, this.a, 0, 3);
			System.arraycopy(b, 0, this.b, 0, 3);
			System.arraycopy(c, 0, this.c, 0, 3);
			System.arraycopy(colors, 0, this.colors, 0, 3);
			this.texture = texture;
			this.uv = uv;
			this.transparency = transparency;
			this.lift = lift;
			this.bias = bias;
		}

		double reciprocalDepth() { return adjustedDepth((a[2] + b[2] + c[2]) / 3, lift, bias); }
	}

	ReplayRaster() { setBrightness(DEFAULT_BRIGHTNESS); }

	private static float mix(float a, float b, float f) { return a + (b - a) * f; }

	static final int BACKGROUND = 0x171b22;

	void reset(BufferedImage image, float x, float y, float height, float yaw, float pitch, float distance)
	{
		reset(image, x, y, height, yaw, pitch, distance, BACKGROUND);
	}

	void reset(BufferedImage image, float x, float y, float height, float yaw, float pitch, float distance, int sky)
	{
		rgb = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		overflow = translucentPass = false;
		Arrays.fill(rgb, sky);
		Arrays.fill(depth, 0);
		clearFaces();
		focusX = x * 128;
		focusY = y * 128;
		this.height = height;
		sy = (float) Math.sin(yaw * ANGLE);
		cy = (float) Math.cos(yaw * ANGLE);
		sp = (float) Math.sin(pitch * ANGLE);
		cp = (float) Math.cos(pitch * ANGLE);
		this.distance = distance;
	}

	void setBrightness(double value)
	{
		double next = Double.isFinite(value) && value > 0 ? value : DEFAULT_BRIGHTNESS;
		if (next == brightness) return;
		brightness = next;
		for (int i = 0; i < palette.length; i++)
			palette[i] = (int) Math.round(255 * Math.pow(i / 255.0, brightness));
	}

	float[] project(float x, float y, float h)
	{
		float[] point = new float[3];
		project(x, y, h, point);
		return point;
	}

	private void project(float x, float y, float h, float[] out)
	{
		float dx = x - focusX, dy = y - focusY, up = h - height;
		float right = dx * cy + dy * sy, away = dy * cy - dx * sy;
		float z = distance + away * cp - up * sp;
		float vertical = away * sp + up * cp;
		screen(right, vertical, z, out);
		if (out.length > 3)
		{
			out[3] = right;
			out[4] = vertical;
			out[5] = z;
		}
	}

	private static void screen(float right, float vertical, float z, float[] out)
	{
		if (z < NEAR)
		{
			out[2] = 0;
			return;
		}
		out[0] = WIDTH * .5f + right * FOCAL / z;
		out[1] = HEIGHT * .5f - vertical * FOCAL / z;
		out[2] = 1 / z;
	}

	void ground(ReplayFloor ground, Map<Integer, ReplayMesh.Texture> textures)
	{
		if (translucentPass) return;
		ground.prepare();
		for (ReplayFloor.Triangle tile : ground.triangles)
		{
			float[][] p = tile.points;
			project(p[0][0], p[0][1], p[0][2], a);
			project(p[1][0], p[1][1], p[1][2], b);
			project(p[2][0], p[2][1], p[2][2], c);
			ReplayMesh.Texture texture = tile.texture < 0 ? null : textures.get(tile.texture);
			face(a, b, c, tile.color, texture, tile.uv, 0, 0, 0);
		}
	}

	void deck(ReplayBoat.Placement deck, Map<Integer, ReplayMesh.Texture> textures)
	{
		for (ReplayFloor.Triangle tile : deck.floor().triangles)
		{
			projectDeck(deck, tile.points[0], a);
			projectDeck(deck, tile.points[1], b);
			projectDeck(deck, tile.points[2], c);
			ReplayMesh.Texture texture = tile.texture < 0 ? null : textures.get(tile.texture);
			face(a, b, c, tile.color, texture, tile.uv, 0, 0, 0);
		}
	}

	private void projectDeck(ReplayBoat.Placement deck, float[] point, float[] out)
	{
		double x = point[0] / 128, y = point[1] / 128;
		project((float) (deck.x(x, y) * 128), (float) (deck.y(x, y) * 128), (float) (deck.base + point[2]), out);
	}

	void mesh(FloatingFrame.Instance instance, Map<Integer, ReplayMesh.Texture> textures, float[][] subject, boolean actor)
	{
		ReplayMesh mesh = instance.mesh;
		float x = instance.x, y = instance.y, h = instance.height, yaw = instance.yaw;
		float floorLift = instance.decoration ? 2 : 0;
		project(x * 128, y * 128, h, a);
		// A sphere entirely outside one view plane cannot cover any pixels.
		// Contouring moves individual vertices off the sphere, so leave those alone.
		if (instance.contour == null)
		{
			float r = mesh.radius + 1;
			if (a[5] + r < NEAR || Math.abs(a[3]) > a[5] * HALF_X + SIDE_X * r
				|| Math.abs(a[4]) > a[5] * HALF_Y + SIDE_Y * r) return;
			if (subject != null && !nearSubject(a, r, subject)) subject = null;
		}
		float sin = (float) Math.sin(yaw * ANGLE), cos = (float) Math.cos(yaw * ANGLE);
		float tilt = instance.pitch * ANGLE;
		float st = tilt == 0 ? 0 : (float) Math.sin(tilt), ct = tilt == 0 ? 1 : (float) Math.cos(tilt);
		int vertices = mesh.vertexCount();
		if (projected.length < vertices) projected = new float[vertices][6];
		for (int i = 0; i < vertices; i++)
		{
			int offset = i * 3;
			float vx = mesh.vertices[offset], vy = mesh.vertices[offset + 1], vz = mesh.vertices[offset + 2];
			if (tilt != 0)
			{
				float yTilt = vy * ct + vz * st;
				vz = vz * ct - vy * st;
				vy = yTilt;
			}
			project(x * 128 + vx * cos + vz * sin, y * 128 + vz * cos - vx * sin, instance.ground(vx, vz) - vy, projected[i]);
		}
		// Keep the shape of foreground arches while letting the player show through.
		boolean fade = subject != null && obscuresSubject(mesh, textures, subject);
		// A cape emblem can sit several units inside the cloth. Paint a layered body
		// in client order against the scene, then commit its nearest actual surface.
		paintingActor = actor && mesh.layered && !translucentPass;
		int count = paintingActor ? order.prepare(mesh, projected) : mesh.faceCount();
		for (int index = 0; index < count; index++)
		{
			int i = paintingActor ? order.face(index) : index;
			int alpha = mesh.transparency(i), material = mesh.material(i);
			if (fade) alpha = Math.max(alpha, 196);
			if ((translucentPass && alpha == 0) || (overflow && alpha != 0)) continue;
			ReplayMesh.Texture texture = material < 0 ? null : textures.get(material);
			mesh.colors(i, faceColors);
			float lift = paintingActor && alpha == 0 ? 0 : floorLift + PRIORITY_STEP * (mesh.priority(i) - mesh.lowestPriority);
			face(projected[mesh.a(i)], projected[mesh.b(i)], projected[mesh.c(i)], faceColors, texture, mesh.uv(i),
				alpha, lift, paintingActor && alpha == 0 ? 0 : CLIENT_BIAS * mesh.bias(i));
		}
		paintingActor = false;
		while (touchedCount > 0)
		{
			int pixel = touched[--touchedCount];
			depth[pixel] = actorDepth[pixel];
			actorDepth[pixel] = 0;
		}
	}

	// Only test individual faces for occlusion if the bounding sphere could
	// intersect a ray from the camera to a sample point on the recorded player.
	private static boolean nearSubject(float[] centre, float radius, float[][] subject)
	{
		for (float[] p : subject)
		{
			if (p[2] <= 0 || (centre[5] - radius) * p[2] > 1) continue;
			float dx = (p[0] - WIDTH * .5f) / FOCAL, dy = (HEIGHT * .5f - p[1]) / FOCAL;
			if (Math.abs(centre[3] - dx * centre[5]) <= radius * (1 + Math.abs(dx))
				&& Math.abs(centre[4] - dy * centre[5]) <= radius * (1 + Math.abs(dy))) return true;
		}
		return false;
	}

	private boolean obscuresSubject(ReplayMesh mesh, Map<Integer, ReplayMesh.Texture> textures, float[][] subject)
	{
		int coverage = 0;
		for (int face = 0; face < mesh.faceCount(); face++)
		{
			if (mesh.transparency(face) >= 128) continue;
			float[] a = projected[mesh.a(face)], b = projected[mesh.b(face)], c = projected[mesh.c(face)];
			if (a[2] == 0 || b[2] == 0 || c[2] == 0) continue;
			float uX = b[1] - c[1], uY = c[0] - b[0], vX = c[1] - a[1], vY = a[0] - c[0];
			float det = uX * (a[0] - c[0]) + uY * (a[1] - c[1]);
			if (det > -.01f) continue;
			float near = Math.max(a[2], Math.max(b[2], c[2]));
			ReplayMesh.Texture texture = null;
			boolean checkedTexture = false;
			for (int i = 0; i < subject.length; i++)
			{
				float[] p = subject[i];
				if ((coverage & (1 << i)) != 0 || p[2] <= 0 || near <= p[2] * 1.02f) continue;
				float dx = p[0] - c[0], dy = p[1] - c[1];
				float u = (uX * dx + uY * dy) / det, v = (vX * dx + vY * dy) / det, w = 1 - u - v;
				if (u < 0 || v < 0 || w < 0) continue;
				float ua = a[2] * u, vb = b[2] * v, wc = c[2] * w, z = ua + vb + wc;
				if (z <= p[2] * 1.02f) continue;
				if (!checkedTexture)
				{
					int material = mesh.material(face);
					texture = material < 0 ? null : textures.get(material);
					if (texture != null) texture = texture.forTriangle(mesh.uv(face), det);
					checkedTexture = true;
				}
				if (texture != null && sample(texture, mesh.uv(face), ua, vb, wc, z) == 0) continue;
				coverage |= 1 << i;
				if (Integer.bitCount(coverage) >= 2) return true;
			}
		}
		return false;
	}

	private void face(float[] a, float[] b, float[] c, int[] colors, ReplayMesh.Texture texture,
			float[][] uv, int transparency, float lift, float bias)
	{
		if (a[2] > 0 && b[2] > 0 && c[2] > 0)
		{
			submit(a, b, c, colors, texture, uv, transparency, lift, bias);
		}
		else if (a[2] > 0 || b[2] > 0 || c[2] > 0)
		{
			clipFace(a, b, c, colors, texture, uv, transparency, lift, bias);
		}
	}

	private void clipFace(float[] a, float[] b, float[] c, int[] colors, ReplayMesh.Texture texture,
			float[][] uv, int transparency, float lift, float bias)
	{
		float[][] vertices = {a, b, c}, clipped = new float[4][];
		int[] shades = new int[4];
		float[][] coordinates = texture == null ? null : new float[4][];
		int count = 0;
		for (int i = 0; i < 3; i++)
		{
			int next = (i + 1) % 3;
			float[] from = vertices[i], to = vertices[next];
			boolean inside = from[2] > 0;
			if (inside)
			{
				clipped[count] = from;
				shades[count] = colors[i];
				if (coordinates != null) coordinates[count] = uv[i];
				count++;
			}
			if (inside != (to[2] > 0))
			{
				float t = (NEAR - from[5]) / (to[5] - from[5]);
				float[] point = new float[3];
				screen(mix(from[3], to[3], t), mix(from[4], to[4], t), NEAR, point);
				clipped[count] = point;
				shades[count] = mixColor(colors[i], colors[next], t);
				if (coordinates != null)
				{
					coordinates[count] = new float[] {mix(uv[i][0], uv[next][0], t), mix(uv[i][1], uv[next][1], t)};
				}
				count++;
			}
		}
		for (int i = 1; i + 1 < count; i++)
		{
			int[] triangleColors = {shades[0], shades[i], shades[i + 1]};
			float[][] triangleUv = coordinates == null ? null : new float[][] {coordinates[0], coordinates[i], coordinates[i + 1]};
			submit(clipped[0], clipped[i], clipped[i + 1], triangleColors, texture, triangleUv, transparency, lift, bias);
		}
	}

	private void submit(float[] a, float[] b, float[] c, int[] colors, ReplayMesh.Texture texture,
			float[][] uv, int transparency, float lift, float bias)
	{
		// Cull after clipping. Some scenery has a black underside that crosses sloping ground.
		if (determinant(a, b, c) > -.01f) return;
		if (transparency == 0)
		{
			triangle(a, b, c, colors, texture, uv, 0, lift, bias);
			return;
		}
		if (overflow
				|| Math.max(a[0], Math.max(b[0], c[0])) <= 0 || Math.min(a[0], Math.min(b[0], c[0])) >= WIDTH
				|| Math.max(a[1], Math.max(b[1], c[1])) <= 0 || Math.min(a[1], Math.min(b[1], c[1])) >= HEIGHT) return;
		if (faceCount == MAX_TRANSLUCENT_FACES)
		{
			if (!translucentPass)
			{
				overflow = true;
				return;
			}
			drawTranslucentFaces();
		}
		if (translucent[faceCount] == null) translucent[faceCount] = new TranslucentFace();
		translucent[faceCount++].set(a, b, c, colors, texture, uv, transparency, lift, bias);
	}

	private void clearFaces()
	{
		// Reuse the vertex and color arrays within this replay without pinning textures.
		while (faceCount > 0)
		{
			TranslucentFace face = translucent[--faceCount];
			face.texture = null;
			face.uv = null;
		}
	}

	// Dense scenes replay transparency in bounded batches against the finished opaque depth buffer.
	boolean repeatForTransparency()
	{
		if (!overflow) return false;
		clearFaces();
		overflow = false;
		translucentPass = true;
		return true;
	}

	void drawTranslucentFaces()
	{
		Arrays.sort(translucent, 0, faceCount, Comparator.comparingDouble(TranslucentFace::reciprocalDepth));
		for (int i = 0; i < faceCount; i++)
		{
			TranslucentFace face = translucent[i];
			triangle(face.a, face.b, face.c, face.colors, face.texture, face.uv, face.transparency, face.lift, face.bias);
		}
		clearFaces();
	}

	static float determinant(float[] a, float[] b, float[] c)
	{
		return (b[1] - c[1]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[1] - c[1]);
	}

	// Apply the stronger of the native face bias and Studio's priority lift, once.
	// Preserve geometric depth for texture coordinates and the geometry's screen position.
	private static float adjustedDepth(float z, float lift, float bias)
	{
		return lift == 0 ? z * (1 + bias) : Math.max(z * (1 + bias), z / (1 - lift * z));
	}

	private void triangle(float[] a, float[] b, float[] c, int[] colors, ReplayMesh.Texture texture,
			float[][] uv, int transparency, float lift, float bias)
	{
		float det = determinant(a, b, c);
		if (Math.abs(det) < .01f) return;
		int minX = Math.max(0, (int) Math.floor(Math.min(a[0], Math.min(b[0], c[0]))));
		int maxX = Math.min(WIDTH, (int) Math.ceil(Math.max(a[0], Math.max(b[0], c[0]))));
		int minY = Math.max(0, (int) Math.floor(Math.min(a[1], Math.min(b[1], c[1]))));
		int maxY = Math.min(HEIGHT, (int) Math.ceil(Math.max(a[1], Math.max(b[1], c[1]))));
		if (minX >= maxX || minY >= maxY) return;
		float du = (b[1] - c[1]) / det, dv = (c[1] - a[1]) / det;
		float duY = (c[0] - b[0]) / det, dvY = (a[0] - c[0]) / det;
		if (texture != null) texture = texture.forTriangle(uv, det);
		boolean ownsU = transparency == 0 || ownsEdge(b, c, det);
		boolean ownsV = transparency == 0 || ownsEdge(c, a, det);
		boolean ownsW = transparency == 0 || ownsEdge(a, b, det);
		float xx = minX + .5f - c[0];
		int ca = colors[0], cb = colors[1], cc = colors[2];
		boolean flat = ca == cb && cb == cc;
		for (int y = minY; y < maxY; y++)
		{
			float yy = y + .5f - c[1];
			float u = xx * du + yy * duY, v = xx * dv + yy * dvY;
			for (int x = minX, i = y * WIDTH + x; x < maxX; x++, i++, u += du, v += dv)
			{
				float w = 1 - u - v;
				if (u < -.0001f || v < -.0001f || w < -.0001f) continue;
				if ((!ownsU && u <= .0001f) || (!ownsV && v <= .0001f) || (!ownsW && w <= .0001f)) continue;
				float ua = a[2] * u, vb = b[2] * v, wc = c[2] * w, z = ua + vb + wc;
				float test = adjustedDepth(z, lift, bias);
				if (test <= depth[i]) continue;
				int color;
				if (texture != null)
				{
					int pixel = sample(texture, uv, ua, vb, wc, z);
					if (pixel == 0) continue;
					color = darken(pixel, light(ca, cb, cc, 0, u, v, w) / 128);
				}
				else if (flat)
				{
					color = ca;
				}
				else
				{
					color = ReplayMesh.rgb(light(ca, cb, cc, 16, u, v, w), light(ca, cb, cc, 8, u, v, w),
							light(ca, cb, cc, 0, u, v, w));
				}
				int lit = texture == null ? shade(color) : color;
				if (transparency == 0)
				{
					if (paintingActor)
					{
						if (actorDepth[i] == 0) touched[touchedCount++] = i;
						actorDepth[i] = Math.max(actorDepth[i], test);
					}
					else
					{
						depth[i] = test;
					}
					rgb[i] = lit;
				}
				else
				{
					rgb[i] = mixColor(lit, rgb[i], transparency / 256f);
				}
			}
		}
	}

	private static boolean ownsEdge(float[] start, float[] end, float det)
	{
		float dy = end[1] - start[1], dx = end[0] - start[0];
		return det > 0 ? dy > 0 || dy == 0 && dx < 0 : dy < 0 || dy == 0 && dx > 0;
	}

	private static int mixColor(int a, int b, float t)
	{
		return ReplayMesh.rgb(mix(a >> 16 & 255, b >> 16 & 255, t), mix(a >> 8 & 255, b >> 8 & 255, t),
				mix(a & 255, b & 255, t));
	}

	private static int sample(ReplayMesh.Texture texture, float[][] uv, float a, float b, float c, float depth)
	{
		return texture.sample((a * uv[0][0] + b * uv[1][0] + c * uv[2][0]) / depth,
				(a * uv[0][1] + b * uv[1][1] + c * uv[2][1]) / depth);
	}

	private int shade(int rgb)
	{
		return palette[rgb >> 16 & 255] << 16 | palette[rgb >> 8 & 255] << 8 | palette[rgb & 255];
	}

	private static float light(int a, int b, int c, int shift, float u, float v, float w)
	{
		return (a >> shift & 255) * u + (b >> shift & 255) * v + (c >> shift & 255) * w;
	}

	void contactShadow(float x, float y, float h)
	{
		if (translucentPass) return;
		float[] center = project((x + .12f) * 128, (y + .10f) * 128, h);
		float[] px = project((x + .60f) * 128, (y + .10f) * 128, h), py = project((x + .12f) * 128, (y + .48f) * 128, h);
		if (center[2] <= 0 || px[2] <= 0 || py[2] <= 0) return;
		float ax = px[0] - center[0], ay = px[1] - center[1], bx = py[0] - center[0], by = py[1] - center[1];
		float det = ax * by - ay * bx;
		if (Math.abs(det) < .5f) return;
		float rx = (float) Math.hypot(ax, bx), ry = (float) Math.hypot(ay, by);
		int x0 = Math.max(0, (int) Math.floor(center[0] - rx)), x1 = Math.min(WIDTH, (int) Math.ceil(center[0] + rx));
		int y0 = Math.max(0, (int) Math.floor(center[1] - ry)), y1 = Math.min(HEIGHT, (int) Math.ceil(center[1] + ry));
		for (int j = y0; j < y1; j++)
		{
			for (int i = x0; i < x1; i++)
			{
				int offset = j * WIDTH + i;
				float dx = i + .5f - center[0], dy = j + .5f - center[1];
				float u = (by * dx - bx * dy) / det, v = (ax * dy - ay * dx) / det;
				float falloff = 1 - u * u - v * v;
				if (depth[offset] > 0 && falloff > 0) rgb[offset] = darken(rgb[offset], 1 - .39f * falloff * falloff);
			}
		}
	}

	private static int darken(int rgb, float light)
	{
		return ReplayMesh.rgb((rgb >> 16 & 255) * light, (rgb >> 8 & 255) * light, (rgb & 255) * light);
	}

}
