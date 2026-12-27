package gg.embertide.runelite.viewer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Resolve whole figures on a shared tile before spending the model budget on them. */
final class ReplayActors
{
	private static final double TICK = .6;

	static final class Figure
	{
		final Recording.Actor actor;
		final Recording.Sample sample;
		final Recording.Appearance appearance;
		final int npc;
		final double distance, eyeDistance;
		FloatingFrame.Instance instance, effect;

		Figure(Recording.Actor actor, Recording.Sample sample, Recording.Appearance appearance,
			int npc, double distance, double eyeDistance)
		{
			this.actor = actor;
			this.sample = sample;
			this.appearance = appearance;
			this.npc = npc;
			this.distance = distance;
			this.eyeDistance = eyeDistance;
		}
	}

	private static final class Tile
	{
		Figure closest, lowest;
		boolean slotted = true;

		void add(Figure figure)
		{
			if (closest == null || figure.eyeDistance < closest.eyeDistance) closest = figure;
			if (figure.sample.slot < 0) slotted = false;
			if (lowest == null || figure.sample.slot < lowest.sample.slot) lowest = figure;
		}

		Figure winner() { return slotted ? lowest : closest; }
	}

	static List<Figure> visible(Recording recording, Recording.Scene scene, Recording.Sample origin,
		double time, ReplayCamera camera, CacheModels models)
	{
		double radius = camera.distance * Math.cos(camera.pitch * ReplayRaster.ANGLE) / 128;
		double eyeX = origin.x + camera.x + radius * Math.sin(camera.yaw * ReplayRaster.ANGLE);
		double eyeY = origin.y + camera.y - radius * Math.cos(camera.yaw * ReplayRaster.ANGLE);
		Map<Long, Tile> resting = new HashMap<>();
		List<Figure> visible = new ArrayList<>();
		for (Recording.Actor actor : scene.actors.values())
		{
			Recording.Sample at = actor.sample(time);
			if (at == null || at.plane != origin.plane || Math.abs(at.x - origin.x) > 24 || Math.abs(at.y - origin.y) > 24) continue;
			Recording.Appearance appearance = recording.appearance(actor.id, time);
			int npc = models.npcId(actor, at, appearance);
			// Motion is already centred. A tick pose names the south-west tile of a large NPC.
			Recording.Sample next = actor.sample(time + TICK);
			if (npc >= 0 && (!at.precise || next != null && !next.precise))
			{
				double offset = (models.npcSize(npc) - 1) * .5;
				if (!at.precise) { at.x += offset; at.y += offset; }
				if (next != null && !next.precise) { next.x += offset; next.y += offset; }
			}
			boolean player = "player".equals(actor.id);
			Figure figure = new Figure(actor, at, appearance, npc,
				player ? -1 : distance(at, origin.x, origin.y), distance(at, eyeX, eyeY));
			boolean settled = next == null || (next.plane == at.plane && Math.abs(next.x - at.x) < .01 && Math.abs(next.y - at.y) < .01);
			if (settled)
			{
				long tile = Recording.Scene.block((int) Math.floor(at.x), (int) Math.floor(at.y), at.plane);
				resting.computeIfAbsent(tile, ignored -> new Tile()).add(figure);
			}
			// Keep walkers and the recorder even when someone else wins the tile.
			if (player || !settled) visible.add(figure);
		}
		for (Tile tile : resting.values())
		{
			Figure winner = tile.winner();
			if (!"player".equals(winner.actor.id)) visible.add(winner);
		}
		visible.sort(Comparator.comparingDouble((Figure f) -> f.distance).thenComparing(f -> f.actor.id));
		return visible;
	}

	private static double distance(Recording.Sample at, double x, double y)
	{
		double dx = x - at.x, dy = y - at.y;
		return dx * dx + dy * dy;
	}
}
