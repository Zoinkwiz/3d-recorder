package gg.embertide.runelite.viewer;

import lombok.RequiredArgsConstructor;
import java.util.*;

final class TileGeometry {
	private static final int[][] POINTS = {
		{0,0}, {64,0}, {128,0}, {128,64}, {128,128}, {64,128}, {0,128}, {0,64},
		{64,32}, {96,64}, {64,96}, {32,64}, {32,32}, {96,32}, {96,96}, {32,96}
	};

	private static final List<List<Face>> SHAPES = new ArrayList<>();
	static {
		// Each triangle has a material (underlay or overlay) and three vertex indices.
		// Vertices 0–3 are the four corners, followed by any extra point codes.
		shape("U123 U013");
		shape("O123 O013");
		shape("U123 O013");
		shape("U012 U024 O043", 6);
		shape("U014 U043 O124", 6);
		shape("U043 O012 O024", 6);
		shape("U124 O014 O043", 6);
		shape("U412 U425 O045 O053", 2, 6);
		shape("U412 U423 U435 O045", 2, 8);
		shape("U045 O412 O423 O435", 2, 8);
		shape("U015 U145 U124 O053 O543 O423", 11, 12);
		shape("O015 O145 O124 U053 U543 U423", 11, 12);
		shape("O054 O015 U043 U453 U523 U125", 13, 14);
	}

	private static void shape(String triangles, int... extras) {
		String[] faces = triangles.split(" ");
		for (int rotation = 0; rotation < 4; rotation++) {
			SHAPES.add(List.copyOf(build(faces, extras, rotation)));
		}
	}

	static List<Face> faces(int shape, int rotation) {
		if (shape < 0 || shape >= SHAPES.size()/4) throw new IllegalArgumentException("Unknown floor shape " + shape);
		return SHAPES.get(shape*4 + (rotation & 3));
	}

	private static List<Face> build(String[] faces, int[] extras, int rotation) {
		var vertices = new Vertex[4 + extras.length];
		for (int i = 0; i < vertices.length; i++) {
			int code = i < 4 ? 2*i + 1 : extras[i-4];
			if (code <= 8 && (code & 1) == 0) {
				code = ((code - 2*rotation - 1) & 7) + 1;
			} else if (code > 8 && code <= 12) {
				code = ((code - 9 - rotation) & 3) + 9;
			} else if (code > 12) {
				code = ((code - 13 - rotation) & 3) + 13;
			}
			int corner = code <= 8 ? (code - 1)/2 : code <= 12 ? code - 9 : code - 13;
			boolean midpoint = code <= 8 ? (code & 1) == 0 : code <= 12;
			vertices[i] = new Vertex(POINTS[code - 1][0], POINTS[code - 1][1], corner, midpoint ? (corner + 1) & 3 : corner);
		}
		List<Face> result = new ArrayList<>();
		for (String face : faces) {
			var points = new Vertex[3];
			for (int j = 0; j < 3; j++) {
				int index = face.charAt(j + 1) - '0';
				points[j] = vertices[index < 4 ? (index - rotation) & 3 : index];
			}
			result.add(new Face(face.charAt(0) == 'O', points));
		}
		return result;
	}

	@RequiredArgsConstructor
	static final class Vertex {
		final int x, z, cornerA, cornerB;

		double interpolate(double[] values) { return (values[cornerA] + values[cornerB])/2; }
	}

	@RequiredArgsConstructor
	static final class Face {
		final boolean overlay;
		final Vertex[] vertices;
	}
}
