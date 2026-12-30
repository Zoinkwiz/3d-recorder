package gg.embertide.runelite.viewer;

import com.google.gson.*;
import java.util.*;
import static gg.embertide.runelite.viewer.ReplayJson.*;
import static gg.embertide.runelite.viewer.Recording.*;

final class ReplayReview {
	private static final int LEAD_TICKS=3;
	private static final double TICK=.6;
	private final List<Sample> ticks = new ArrayList<>();
	private int hits, targets, iconChanges, iconActors;
	boolean hasBars;
	private double death = Double.NaN;
	boolean deathClip;
	double reviewStart=Double.NaN;

	boolean hasCombat() { return hits>0 || iconChanges>0 || hasBars; }

	void health(Sample sample, String id, JsonElement height, JsonElement ratio, JsonElement scale) {
		sample.logicalHeight = unsigned(height,4096);
		if (ratio == null || scale == null) return;
		int n=u16(ratio), max=u16(scale), animation=sample.animation;
		// The player jump meter occupies the same slot as a health bar.
		boolean charge=max==50 && n>=0 && n <= max && (id.equals("player") || id.startsWith("player:"))
			&& (animation==15256 || animation==15257 || animation==15260 && n==0);
		sample.bar = charge ? ReplayHit.Bar.charge(n)
			: ReplayHit.Bar.of(n, max, max);
		hasBars |= sample.bar != ReplayHit.Bar.HIDDEN;
	}

	// Only the fixed prayer sprite table is recognised. Ignore arbitrary archive IDs.
	void icons(Scene scene, JsonArray changes, double time) {
		for (var row : changes) {
			if (iconChanges>=100_000) break;
			var entry = ReplayScreen.array(row);
			if (entry == null || entry.size()<3) continue;
			String id = actorId(entry.get(0));
			if (id == null) continue;
			int prayer=unsigned(entry.get(1), 14);
			for (int i=3; prayer<0 && i+1 < entry.size(); i += 2) {
				if (unsigned(entry.get(i), 440)==440)
					prayer = unsigned(entry.get(i+1), 14);
			}
			var track = scene.prayers.get(id);
			if (track == null) {
				if (prayer<0 || iconActors>=16_384) continue;
				scene.prayers.put(id, track = new ArrayList<>());
				iconActors++;
			}
			track.add(new Variant(time, prayer));
			iconChanges++;
		}
	}

	void hit(Scene scene, JsonObject payload, double time) {
		String id = actorId(payload.get("target"));
		if (hits>=200_000 || id == null) return;
		var hit = ReplayHit.read(time, payload, id.equals("player"));
		if (hit == null) return;
		var track = scene.hits.get(id);
		if (track == null) {
			if (targets>=16_384) return;
			targets++;
			scene.hits.put(id, track = new ArrayList<>());
		}
		track.add(hit);
		hits++;
	}

	void death(double time, double trigger) {
		if (Double.isNaN(death) || Math.abs(time-trigger) < Math.abs(death-trigger)) death = time;
	}

	void finish(Recording recording, boolean local) {
		for (var scene : recording.scenes) {
			var player = scene.actors.get("player");
			if (player == null) continue;
			for (var pose : player.poses) {
				if (ticks.isEmpty() || pose.t > ticks.get(ticks.size()-1).t) ticks.add(pose);
			}
		}
		if (!local) return;
		if (deathClip && Double.isNaN(death)) death = recording.clipAt;
		if (!(death>=0 && death <= recording.duration)) return;

		double anchor=death;
		var received = recording.sceneAt(death).hits.get("player");
		for (int i=floor(received, death); i>=0; i--) {
			var hit = received.get(i);
			if (death-hit.time() > LEAD_TICKS*TICK) break;
			if (hit.damage()) { anchor = hit.time(); break; }
		}
		reviewStart = anchor;
		for (int i=0; i < LEAD_TICKS; i++) reviewStart=step(reviewStart, recording.duration, false);
	}

	double step(double from, double duration, boolean forward) {
		if (ticks.size()<2) return Math.max(0, Math.min(duration, from+(forward ? TICK : -TICK)));
		int i=forward ? floor(ticks, from)+1 : floor(ticks, Math.nextDown(from));
		return i<0 ? 0 : i >= ticks.size() ? duration : ticks.get(i).t;
	}

	String readout(Recording recording, double time) {
		ReplayHit hit = at(recording.sceneAt(time).hits.get("player"), time);
		return hit != null && time < hit.end ? hit.readout() : "";
	}
}
