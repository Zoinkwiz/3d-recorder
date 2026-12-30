package gg.embertide.runelite.viewer;

import lombok.RequiredArgsConstructor;
import java.util.*;

final class TileGeometry {
	private static final int[][] POINTS = ViewerData.read("points", int[][].class);
	private static final List<List<Face>> SHAPES = new ArrayList<>();
	static {
		var faces = ViewerData.read("faces", String[].class);
		var extras = ViewerData.read("extras", int[][].class);
		for (int i=0; i < faces.length; i++) {
			var triangles = faces[i].split(" ");
			for (int r=0; r<4; r++) SHAPES.add(List.copyOf(build(triangles,extras[i],r)));
		}
	}

	static List<Face> faces(int shape, int rotation) {
		if (shape<0 || shape >= SHAPES.size()/4) throw new IllegalArgumentException("Unknown floor shape " + shape);
		return SHAPES.get(shape*4+(rotation & 3));
	}

	private static List<Face> build(String[] faces, int[] extras, int rotation) {
		var vertices = new Vertex[4+extras.length];
		for (int i=0; i < vertices.length; i++) {
			int code=i<4 ? 2*i+1 : extras[i-4];
			if (code<=8 && (code & 1)==0) {
				code = ((code-2*rotation-1) & 7)+1;
			} else if (code>8 && code<=12) {
				code = ((code-9-rotation) & 3)+9;
			} else if (code>12) {
				code = ((code-13-rotation) & 3)+13;
			}
			int corner=code<=8 ? (code-1)/2 : code<=12 ? code-9 : code-13;
			boolean midpoint=code<=8 ? (code & 1)==0 : code<=12;
			vertices[i] = new Vertex(POINTS[code-1][0], POINTS[code-1][1], corner, midpoint ? (corner+1) & 3 : corner);
		}
		List<Face> result = new ArrayList<>();
		for (String face : faces) {
			var points = new Vertex[3];
			for (int j=0; j<3; j++) {
				int index=face.charAt(j+1) - '0';
				points[j] = vertices[index<4 ? (index-rotation) & 3 : index];
			}
			result.add(new Face(face.charAt(0) == 'O', points));
		}
		return result;
	}

	@RequiredArgsConstructor
	static final class Vertex {
		final int x, z, cornerA, cornerB;

		double interpolate(double[] values) { return (values[cornerA]+values[cornerB])/2; }
	}

	@RequiredArgsConstructor
	static final class Face {
		final boolean overlay;
		final Vertex[] vertices;
	}
}
