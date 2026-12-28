package gg.embertide.runelite.viewer;

import gg.embertide.runelite.viewer.Recording.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import static java.lang.Math.*;

final class ReplayActors {
	private static final double TICK = .6;

	@RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
	static final class Figure {
		final Actor actor;
		final Sample sample;
		final Appearance appearance;
		final int npc;
		final double distance, eyeDistance;
		FloatingFrame.Instance instance, effect;
	}

	private static final class Tile {
		Figure closest, lowest;
		boolean slotted = true;

		void add(Figure figure) {
			if (closest == null || figure.eyeDistance < closest.eyeDistance) closest = figure;
			if (figure.sample.slot < 0) slotted = false;
			if (lowest == null || figure.sample.slot < lowest.sample.slot) lowest = figure;
		}

		Figure winner() { return slotted ? lowest : closest; }
	}

	static List<Figure> visible(Recording recording, Scene scene, Sample origin,
		double time, ReplayCamera camera, CacheModels models) {
		double radius = camera.distance*cos(camera.pitch*ReplayRaster.ANGLE)/128;
		double eyeX = origin.x + camera.x + radius*sin(camera.yaw*ReplayRaster.ANGLE);
		double eyeY = origin.y + camera.y - radius*cos(camera.yaw*ReplayRaster.ANGLE);
		Map<Long, Tile> resting = new HashMap<>();
		List<Figure> visible = new ArrayList<>();
		for (var actor : scene.actors.values()) {
			Sample at = actor.sample(time);
			if (at == null || at.plane != origin.plane || abs(at.x - origin.x) > 24 || abs(at.y - origin.y) > 24) continue;
			Appearance appearance = recording.appearance(actor.id, time);
			int npc = models.npcId(actor, at, appearance);
			Sample next = actor.sample(time + TICK);
			if (npc >= 0 && (!at.precise || next != null && !next.precise)) {
				double offset = (models.npcSize(npc) - 1)*.5;
				if (!at.precise) { at.x += offset; at.y += offset; }
				if (next != null && !next.precise) { next.x += offset; next.y += offset; }
			}
			boolean player = "player".equals(actor.id);
			var figure = new Figure(actor, at, appearance, npc,
				player ? -1 : distance(at, origin.x, origin.y), distance(at, eyeX, eyeY));
			boolean settled = next == null || (next.plane == at.plane && abs(next.x - at.x) < .01 && abs(next.y - at.y) < .01);
			if (settled) {
				long tile = Scene.block((int) floor(at.x), (int) floor(at.y), at.plane);
				resting.computeIfAbsent(tile, ignored -> new Tile()).add(figure);
			}

			if (player || !settled) visible.add(figure);
		}
		for (var tile : resting.values()) {
			Figure winner = tile.winner();
			if (!"player".equals(winner.actor.id)) visible.add(winner);
		}
		visible.sort(Comparator.comparingDouble((Figure f) -> f.distance).thenComparing(f -> f.actor.id));
		return visible;
	}

	private static double distance(Sample at, double x, double y) {
		double dx = x - at.x, dy = y - at.y;
		return dx*dx + dy*dy;
	}
}
