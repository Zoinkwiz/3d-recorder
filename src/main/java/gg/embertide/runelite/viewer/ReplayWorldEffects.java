package gg.embertide.runelite.viewer;

import com.google.gson.*;
import gg.embertide.runelite.viewer.Recording.*;
import java.util.*;
import lombok.*;
import static gg.embertide.runelite.viewer.ReplayJson.*;
import static java.lang.Math.*;
import static gg.embertide.runelite.viewer.ReplayScreen.array;

final class ReplayWorldEffects {
	static final int MAX_ATTEMPTS=12;
	private static final int MAX_SLOTS=64;
	private final List<Event> events = new ArrayList<>();
	private final Map<Integer, Event> stationary = new HashMap<>();
	final List<List<Event>> slots = new ArrayList<>();

	private static double optional(JsonObject p, String key) { return p.has(key) ? number(p.get(key)) : 0; }

	int graphics(double time, JsonObject p, int remaining) {
		JsonArray spawn = array(p.get("spawn")), ran = array(p.get("ran")), end = array(p.get("end"));
		int count=0;
		if (spawn != null) for (int i=0; i < spawn.size() && count < remaining; i++) {
			JsonArray values = array(spawn.get(i));
			if (values == null || values.size()!=7) continue;
			int key=unsigned(values.get(0), Integer.MAX_VALUE), id=u16(values.get(1));
			int plane=unsigned(values.get(4), 3), frame=u16(values.get(6));
			double x=number(values.get(2)), y=number(values.get(3)), height=number(values.get(5));
			double elapsed=ran != null && i < ran.size() ? number(ran.get(i)) : 0;
			if (key<1 || id<0 || plane<0 || frame<0 || stationary.containsKey(key)
				|| !(x>=0 && x<=65535 && y>=0 && y<=65535 && abs(height)<=1_000_000
				&& elapsed>=0 && elapsed<=10800)) continue;
			var event = new Event(id, time, Double.POSITIVE_INFINITY, frame, elapsed,
				new Point(null,x,y,plane), height, null, 0, 0, 0);
			events.add(event);
			stationary.put(key, event);
			count++;
		}
		if (end != null) for (var key : end) {
			var event = stationary.get(unsigned(key, Integer.MAX_VALUE));
			if (event != null) event.end = min(event.end, time);
		}
		return count;
	}

	boolean projectile(double time, JsonObject p) {
		int id=u16(p.get("graphic"));
		double start=time+number(p.get("start_in")), end=time+number(p.get("end_in"));
		double h0=optional(p, "start_height"), h1=optional(p, "end_height");
		double slope=optional(p, "slope"), lead=optional(p, "start_pos");
		if (id<0 || !(end > start && end-start<30 && abs(start-time)<30
			&& abs(h0)<=65535 && abs(h1)<=65535 && abs(slope)<=255
			&& lead>=0 && lead<=65535)) return false;
		Point from = endpoint(p.get("source"), p.get("from")), to = endpoint(p.get("target"), p.get("to"));
		if (from == null || to == null) return false;
		events.add(new Event(id,start,end,0,0,from,h0,to,h1,slope,lead));
		return true;
	}

	private static Point endpoint(JsonElement actor, JsonElement tile) {
		String id = actorId(actor);
		JsonArray point = array(tile);
		if (point != null && point.size()==3) {
			int x=u16(point.get(0)), y=u16(point.get(1)), plane=unsigned(point.get(2), 3);
			if (x>=0 && y>=0 && plane>=0) return new Point(id, x+.5, y+.5, plane);
		}
		return id == null ? null : new Point(id,0,0,-1);
	}

	void finish(Scene scene) {
		events.sort(Comparator.comparingDouble(Event::time));
		Map<Actor, List<Event>> aimed = new HashMap<>();
		for (var shot : events) {
			var target = shot.to == null ? null : scene.actors.get(shot.to.actor);
			if (target != null) aimed.computeIfAbsent(target, k -> new ArrayList<>()).add(shot);
		}
		aimed.forEach(ReplayWorldEffects::impacts);

		pack(true, MAX_SLOTS-min(MAX_ATTEMPTS, stationary.size()));
		pack(false, MAX_SLOTS);
		events.clear();
		stationary.clear();
	}

	// Some spells set the target graphic a second before launch, even mid-splash.
	private static void impacts(Actor actor, List<Event> shots) {
		int first=0, ice=0, staff=0;
		double since=-1, start=-1;
		for (var pose : actor.poses) {
			var g = pose.graphic;
			if (g == null) continue;
			if (since != g.start) {
				since = start = g.start;
				while (first < shots.size() && (shots.get(first).start < since-.65 || shots.get(first).end <= since)) first++;
				if (first < shots.size() && shots.get(first).start <= since+.05) start = shots.get(first).end;
			}
			int id=g.id==369 ? 368 : g.id==1042 || g.id==85 ? 1040 : -1;
			if (id>=0) {
				int i=id==368 ? ice : staff;
				while (i < shots.size()) {
					var shot = shots.get(i);
					if (shot.start > pose.t+1.05) break;
					i++;
					if (shot.id == id && shot.start >= pose.t+.95) {
						start = shot.end;
						break;
					}
				}
				if (id==368) ice = i;
				else staff = i;
			}
			if (start != since) pose.graphic = new Graphic(g.id, g.height, start);
		}
	}

	private void pack(boolean projectiles, int limit) {
		int first=slots.size();
		for (var event : events) {
			if ((event.to != null) != projectiles || event.end <= event.start) continue;
			int index=first;
			while (index < slots.size()) {
				var slot = slots.get(index);
				if (slot.get(slot.size()-1).end <= event.start) break;
				index++;
			}
			if (index >= limit) continue;
			if (index == slots.size()) slots.add(new ArrayList<>());
			slots.get(index).add(event);
		}
	}

	@RequiredArgsConstructor
	static final class Point {
		final String actor;
		final double x, y;
		final int plane;

		Point at(Scene scene, CacheModels models, double time) {
			var track = actor == null ? null : scene.actors.get(actor);
			var pose = track == null ? null : track.sample(time);
			if (pose == null) return this;
			int npc=pose.npcId>=0 ? pose.npcId : track.npcId;
			double offset=npc<0 || pose.precise ? 0 : (models.npcSize(npc)-1)*.5;
			return new Point(null, pose.x+offset, pose.y+offset, pose.plane);
		}
	}

	@AllArgsConstructor
	static final class Event implements Timed {
		final int id;
		final double start;
		double end;
		final int frame;
		final double elapsed;
		final Point from;
		final double h0;
		final Point to;
		final double h1, slope, lead;

		public double time() { return start; }

		Place at(Scene scene, CacheModels models, int plane, double time) {
			if (!(time >= start && time < end)) return null;
			if (to == null) return from.plane == plane ? new Place(from.x,from.y,h0,0,0) : null;
			Point a = from.at(scene, models, start), b = to.at(scene, models, time);
			if (a.plane != plane || b.plane != plane) return null;

			double dx=b.x-a.x, dy=b.y-a.y, tiles=hypot(dx, dy);
			double u = (time-start)/(end-start), skip=tiles>0 ? min(1, lead/(tiles*128)) : 0;
			double f=skip+u*(1-skip), run=tiles*(1-skip)*128;
			double rise=run*tan(slope*Math.PI/128), curve=h1-h0-rise;
			double height=h0+u*(rise+u*curve);
			if (!(abs(height)<=1_000_000)) return null;
			int yaw = (1024+(int) round(atan2(dx, dy)/ReplayRaster.ANGLE)) & 2047;
			int pitch=run>0 ? (int) round(atan2(rise+2*u*curve, run)/ReplayRaster.ANGLE) : 0;
			return new Place(a.x+f*dx, a.y+f*dy, height, yaw, pitch);
		}
	}

	@RequiredArgsConstructor
	static final class Place {
		final double x, y, height;
		final int yaw, pitch;
	}
}
