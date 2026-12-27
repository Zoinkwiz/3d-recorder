package gg.embertide.runelite.viewer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/** Local replay cues. Use the poses written on each server tick, never the interpolated motion rows. */
final class ReplayReview
{
	private static final int LEAD_TICKS = 3;
	private static final double TICK = .6;
	private final List<Recording.Sample> ticks = new ArrayList<>();
	private int hits, targets;
	private double death = Double.NaN;
	boolean deathClip;
	double reviewStart = Double.NaN;

	boolean hasHits() { return hits > 0; }

	void hit(Recording.Scene scene, JsonObject payload, double time)
	{
		JsonElement target = payload.get("target");
		if (hits >= 200_000 || target == null || !target.isJsonPrimitive() || !target.getAsJsonPrimitive().isString()) return;
		String id = target.getAsString();
		if (id.isEmpty() || id.length() > 256) return;
		ReplayHit hit = ReplayHit.read(time, payload);
		if (hit == null) return;
		List<ReplayHit> track = scene.hits.get(id);
		if (track == null)
		{
			if (targets >= 16_384) return;
			targets++;
			scene.hits.put(id, track = new ArrayList<>());
		}
		track.add(hit);
		hits++;
	}

	void death(double time, double trigger)
	{
		// A rolling buffer can contain a previous death as well as the one that saved this clip.
		if (Double.isNaN(death) || Math.abs(time - trigger) < Math.abs(death - trigger)) death = time;
	}

	void finish(Recording recording, boolean local)
	{
		for (Recording.Scene scene : recording.scenes)
		{
			Recording.Actor player = scene.actors.get("player");
			if (player == null) continue;
			for (Recording.Sample pose : player.poses)
			{
				if (ticks.isEmpty() || pose.t > ticks.get(ticks.size() - 1).t) ticks.add(pose);
			}
		}
		if (!local) return;
		if (deathClip && Double.isNaN(death)) death = recording.clipAt;
		if (!(death >= 0 && death <= recording.duration)) return;

		// The death animation can start a tick or two after the hit. Start before the last
		// nearby damage to the recorder, falling back to the recorded death for other causes.
		double anchor = death;
		List<ReplayHit> received = recording.sceneAt(death).hits.get("player");
		for (int i = Recording.floor(received, death); i >= 0; i--)
		{
			ReplayHit hit = received.get(i);
			if (death - hit.time() > LEAD_TICKS * TICK) break;
			if (hit.damage()) { anchor = hit.time(); break; }
		}
		reviewStart = anchor;
		for (int i = 0; i < LEAD_TICKS; i++) reviewStart = step(reviewStart, recording.duration, false);
	}

	/** Seek strictly before or after the displayed instant, even when playback was already between ticks. */
	double step(double from, double duration, boolean forward)
	{
		// Very early recordings can have motion without any tick poses.
		if (ticks.size() < 2) return Math.max(0, Math.min(duration, from + (forward ? TICK : -TICK)));
		int i = forward ? Recording.floor(ticks, from) + 1 : Recording.floor(ticks, Math.nextDown(from));
		return i < 0 ? 0 : i >= ticks.size() ? duration : ticks.get(i).t;
	}

	String readout(Recording recording, double time)
	{
		ReplayHit hit = Recording.at(recording.sceneAt(time).hits.get("player"), time);
		return hit != null && time < hit.end ? hit.readout() : "";
	}
}
