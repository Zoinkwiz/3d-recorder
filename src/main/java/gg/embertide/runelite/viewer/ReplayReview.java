package gg.embertide.runelite.viewer;

import com.google.gson.*;
import gg.embertide.runelite.viewer.Recording.*;
import java.util.*;

final class ReplayReview {
	private static final int LEAD_TICKS = 3;
	private static final double TICK = .6;
	private final List<Sample> ticks = new ArrayList<>();
	private int hits, targets, iconChanges, iconActors;
	boolean hasPrayers;
	private double death = Double.NaN;
	boolean deathClip;
	double reviewStart = Double.NaN;

	boolean hasHits() { return hits > 0; }

	// Only the fixed prayer sprite table is recognised. Ignore arbitrary archive IDs.
	void icons(Scene scene, JsonArray changes, double time) {
		for (var row : changes) {
			if (iconChanges >= 100_000) break;
			if (!row.isJsonArray()) continue;
			var entry = row.getAsJsonArray();
			if (entry.size() < 3 || !entry.get(0).isJsonPrimitive() || !entry.get(0).getAsJsonPrimitive().isString()) continue;
			String id = entry.get(0).getAsString();
			if (id.isEmpty() || id.length() > 256) continue;
			int prayer = ReplayWorldEffects.integer(entry.get(1), 14);
			for (int i = 3; prayer < 0 && i + 1 < entry.size(); i += 2) {
				if (ReplayWorldEffects.integer(entry.get(i), 440) == 440)
					prayer = ReplayWorldEffects.integer(entry.get(i + 1), 14);
			}
			var track = scene.prayers.get(id);
			if (track == null) {
				if (prayer < 0 || iconActors >= 16_384) continue;
				scene.prayers.put(id, track = new ArrayList<>());
				iconActors++;
			}
			track.add(new Variant(time, prayer));
			iconChanges++;
			hasPrayers = true;
		}
	}

	void hit(Scene scene, JsonObject payload, double time) {
		var target = payload.get("target");
		if (hits >= 200_000 || target == null || !target.isJsonPrimitive() || !target.getAsJsonPrimitive().isString()) return;
		var id = target.getAsString();
		if (id.isEmpty() || id.length() > 256) return;
		var hit = ReplayHit.read(time, payload);
		if (hit == null) return;
		var track = scene.hits.get(id);
		if (track == null) {
			if (targets >= 16_384) return;
			targets++;
			scene.hits.put(id, track = new ArrayList<>());
		}
		track.add(hit);
		hits++;
	}

	void death(double time, double trigger) {
		if (Double.isNaN(death) || Math.abs(time - trigger) < Math.abs(death - trigger)) death = time;
	}

	void finish(Recording recording, boolean local) {
		for (var scene : recording.scenes) {
			var player = scene.actors.get("player");
			if (player == null) continue;
			for (var pose : player.poses) {
				if (ticks.isEmpty() || pose.t > ticks.get(ticks.size() - 1).t) ticks.add(pose);
			}
		}
		if (!local) return;
		if (deathClip && Double.isNaN(death)) death = recording.clipAt;
		if (!(death >= 0 && death <= recording.duration)) return;

		double anchor = death;
		var received = recording.sceneAt(death).hits.get("player");
		for (int i = Recording.floor(received, death); i >= 0; i--) {
			var hit = received.get(i);
			if (death - hit.time() > LEAD_TICKS*TICK) break;
			if (hit.damage()) { anchor = hit.time(); break; }
		}
		reviewStart = anchor;
		for (int i = 0; i < LEAD_TICKS; i++) reviewStart = step(reviewStart, recording.duration, false);
	}

	double step(double from, double duration, boolean forward) {
		if (ticks.size() < 2) return Math.max(0, Math.min(duration, from + (forward ? TICK : -TICK)));
		int i = forward ? Recording.floor(ticks, from) + 1 : Recording.floor(ticks, Math.nextDown(from));
		return i < 0 ? 0 : i >= ticks.size() ? duration : ticks.get(i).t;
	}

	String readout(Recording recording, double time) {
		ReplayHit hit = Recording.at(recording.sceneAt(time).hits.get("player"), time);
		return hit != null && time < hit.end ? hit.readout() : "";
	}
}
