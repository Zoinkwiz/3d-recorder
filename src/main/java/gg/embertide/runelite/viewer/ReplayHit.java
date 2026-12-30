package gg.embertide.runelite.viewer;

import com.google.gson.*;
import java.awt.*;
import java.util.List;
import java.util.Map;
import java.awt.image.BufferedImage;
import lombok.RequiredArgsConstructor;
import net.runelite.client.game.SpriteManager;
import static gg.embertide.runelite.viewer.Recording.*;
import static net.runelite.api.gameval.SpriteID.*;
import static gg.embertide.runelite.viewer.ReplayJson.*;
import static java.lang.Math.*;
import static net.runelite.api.HitsplatID.*;

@RequiredArgsConstructor
final class ReplayHit implements Timed {
	@RequiredArgsConstructor
	private enum Kind {
		DAMAGE(0xa42625), BLOCK(0x254b97), HEAL(0x156f4f), OTHER(0x534e6a);
		final int color;
	}
	final double start, end;
	private final int amount, health, type, flags;
	private static final int LIMIT=32;
	private final boolean timed;
	private final Kind kind;
	private final Bar bar;

	static ReplayHit read(double time, JsonObject payload, boolean self) {
		int amount=u16(payload.get("amount"));
		if (amount<0) return null;
		double duration=number(payload.get("hitsplat_remaining"));
		boolean timed=duration>=0 && duration<=10;
		int type=u16(payload.get("hitsplat_type"));
		int health=u16(payload.get("health_ratio"));
		int scale=u16(payload.get("health_scale"));
		Bar bar = health<0 || scale<1 ? null : Bar.of(health, scale, self ? 30 : scale);
		if (type<0) {
			boolean own = "player".equals(actorId(payload.get("source")));
			type = amount==0 ? own ? BLOCK_ME : BLOCK_OTHER : own ? DAMAGE_ME : DAMAGE_OTHER;
		}
		Kind kind;
		if (type == HEAL) kind = Kind.HEAL;
		else if (amount==0 || type == BLOCK_ME || type == BLOCK_OTHER) kind = Kind.BLOCK;
		else if (type == POISON || type == VENOM || type == BLEED || type == BURN
			|| type >= DAMAGE_ME && type <= DAMAGE_OTHER_WHITE || type >= DAMAGE_MAX_ME && type <= DAMAGE_MAX_ME_WHITE)
			kind = Kind.DAMAGE;
		else kind = Kind.OTHER;
		int flags = (u16(payload.get("hitsplat_tint_disabled"))==1 ? 1 : 0)
			+ (u16(payload.get("hitsplat_maxhit_disabled"))==1 ? 2 : 0);
		return new ReplayHit(time, time+(timed ? duration : 1.2), amount, health, type, flags, timed, kind, bar);
	}

	public double time() { return start; }
	boolean damage() { return kind == Kind.DAMAGE; }

	String readout() {
		String text = kind == Kind.BLOCK ? "Blocked" : damage() ? amount + " damage" : kind == Kind.HEAL ? "Healed " + amount : "Hit " + amount;
		return health<0 ? text : text + " · " + health + " HP";
	}

	static void collect(List<Marker> out, Scene scene, ReplayActors.Figure figure, double time, CacheModels models) {
		if (out.size() >= LIMIT) return;
		var actor = figure.actor;
		var life = at(actor.presence, time);
		double since=life == null ? 0 : life.t;
		var pose = at(actor.poses, time);
		var icon = at(scene.prayers.get(actor.id), time);
		int prayer=icon == null || icon.t < since ? -1 : icon.id;
		var hits = scene.hits.get(actor.id);
		int last=floor(hits, time);
		boolean sampled=pose != null && pose.t >= since;
		int head=sampled && pose.logicalHeight>0 ? pose.logicalHeight : 180;
		Bar bar = sampled && time-pose.t<=1.5 ? pose.bar : null;
		int clearance=0;
		if (last>=0 && hits.get(last).start >= since) {
			var hit = hits.get(last);
			if (hit.bar != null && time-hit.start<=6 && (!sampled || pose.bar == null || hit.start > pose.t)) bar = hit.bar;
			if (time-hit.start<10) clearance = slots(out, figure.instance, hits, last, since, head, time, models);
		}
		if (bar == Bar.HIDDEN) bar = null;
		if (out.size() < LIMIT && (prayer>=0 || bar != null))
			out.add(new Marker(null,figure.instance,clearance,prayer,bar,head,null,0));
	}

	// Rebuild the recent burst on the recording clock, bounding work for dense or malformed rows.
	private static int slots(List<Marker> out, FloatingFrame.Instance actor, List<ReplayHit> hits, int last,
		double since, int head, double time, CacheModels models) {
		var slots = new Marker[4];
		int cursor=0, clearance=0;
		int first=last;
		while (first>0 && last-first+1 < LIMIT && hits.get(first).start-hits.get(first-1).start<10) first--;
		for (int i=first; i <= last; i++) {
			var hit = hits.get(i);
			if (hit.start < since || hit.end <= hit.start) continue;
			var art = models == null ? null : models.mark(hit.type, hit.flags);
			double end=hit.timed || art == null ? hit.end : hit.start+art.duration;
			boolean empty=true;
			for (var m : slots) if (m != null && m.until > hit.start) empty = false;
			if (empty) cursor=0;
			int slot=-1;
			for (int j=0; j<4; j++) {
				int k=cursor;
				cursor = (cursor+1)%4;
				if (slots[k] == null || slots[k].until <= hit.start) { slot = k; break; }
			}
			if (slot<0) {
				int mode=art == null ? 0 : art.mode;
				if (mode!=0 && mode!=1) continue;
				slot=0;
				for (int j=1; j<4; j++)
					if (mode==0 ? slots[j].until < slots[slot].until : slots[j].hit.amount < slots[slot].hit.amount) slot = j;
				if (mode==1 && slots[slot].hit.amount >= hit.amount) continue;
			}
			slots[slot] = new Marker(hit,actor,slot,-1,null,head,art,end);
		}
		for (var m : slots) {
			if (m == null || m.until <= time || out.size() >= LIMIT) continue;
			m.remaining = m.until-time;
			if (m.art != null && m.remaining > m.art.duration+1e-9) continue;
			out.add(m);
			clearance = max(clearance, m.slot==0 ? 1 : 2);
		}
		return clearance;
	}

	static BufferedImage sprite(SpriteManager sprites, int id, int frame) {
		try { return sprites == null ? null : sprites.getSprite(id, frame); }
		catch (RuntimeException missing) { return null; }
	}

	@RequiredArgsConstructor
	static final class Bar {
		static final Bar HIDDEN = new Bar(0,0,0);
		private static final Map<Integer, Integer> WIDE = Map.of(
			40, StandardHealth40.FRONT, 50, StandardHealth50.FRONT, 60, StandardHealth60.FRONT,
			70, StandardHealth70.FRONT, 80, StandardHealth80.FRONT, 90, StandardHealth90.FRONT,
			100, StandardHealth100.FRONT, 120, StandardHealth120.FRONT,
			140, StandardHealth140.FRONT, 160, StandardHealth160.FRONT);
		private final int width, fill, sprite;

		static Bar charge(int fill) { return new Bar(50, fill, StandardCharge50.FRONT); }

		static Bar of(int ratio, int scale, int width) {
			if (ratio<0 || scale<1) return HIDDEN;
			int front=WIDE.getOrDefault(width, StandardHealth30.FRONT);
			if (front == StandardHealth30.FRONT) width=30;
			int fill=ratio==0 ? 0 : max(1, min(width, ratio*width/scale));
			return new Bar(width, fill, front);
		}

		int paint(Graphics2D g, SpriteManager sprites, int x, int bottom) {
			var front = sprite(sprites,sprite,0);
			var back = sprite(sprites, sprite+1, 0);
			if (front == null || back == null) {
				x -= width/2;
				boolean charge=sprite == StandardCharge50.FRONT;
				g.setColor(charge ? Color.DARK_GRAY : Color.RED);
				g.fillRect(x,bottom-5,width,5);
				g.setColor(charge ? Color.YELLOW : Color.GREEN);
				g.fillRect(x,bottom-5,fill,5);
				return bottom-5;
			}
			int w=back.getWidth(), h=back.getHeight(), left=x-w/2;
			int edge=fill==0 ? 0 : fill == width ? w : fill+(w-width)/2;
			g.drawImage(back, left, bottom-h, null);
			g.drawImage(front, left, bottom-h, left+edge, bottom, 0, 0, edge, h, null);
			return bottom-h;
		}
	}

	private static final String[] PRAYER = ViewerData.read("prayers", String[].class);

	@RequiredArgsConstructor
	static final class Marker {
		final ReplayHit hit;
		final FloatingFrame.Instance actor;
		final int slot, prayer;
		final Bar bar;
		final int head;
		final Hitmark art;
		final double until;
		private double remaining;
		private float[] point, centre;

		void project(ReplayRaster raster) {
			float x=actor.x*128, y=actor.y*128;
			point = raster.project(x, y, actor.height+(hit == null ? head : head/2));
			if (hit == null && slot>0) centre = raster.project(x, y, actor.height+head/2);
		}

		void paint(Graphics2D g, int width, int height, SpriteManager sprites) {
			if (point == null || point[2]==0) return;
			int cx=round(point[0]*width/ReplayRaster.WIDTH);
			int cy=round(point[1]*height/ReplayRaster.HEIGHT);
			if (cx<0 || cy<0 || cx >= width || cy >= height) return;
			if (hit == null) {
				cy -= 3;
				if (centre != null) cy = min(cy, round(centre[1]*height/ReplayRaster.HEIGHT)-slot*20+8);
				if (bar != null) cy = bar.paint(g, sprites, cx, cy)-2;
				if (prayer<0) return;
				var icon = sprite(sprites, HEADICONS_PRAYER, prayer);
				if (icon != null) g.drawImage(icon, cx-icon.getWidth()/2, cy-icon.getHeight(), null);
				else label(g, cx, cy-10, PRAYER[prayer], Color.DARK_GRAY);
			} else {
				cx += slot==2 ? -15 : slot==3 ? 15 : 0;
				cy -= slot==0 ? 0 : slot==1 ? 20 : 10;
				if (art == null || !art.paint(g, sprites, cx, cy, hit.amount,
					min(until-remaining-hit.start, art.duration-remaining)/art.duration, remaining))
					label(g, cx, cy, (hit.kind == Kind.HEAL ? "+" : "")+hit.amount, new Color(hit.kind.color));
			}
		}

		private static void label(Graphics2D g, int cx, int cy, String text, Color color) {
			int length=g.getFontMetrics().stringWidth(text);
			int w=max(22, length+10);
			g.setColor(Color.BLACK);
			g.fillRoundRect(cx-w/2-1, cy-10, w+2, 20, 12, 12);
			g.setColor(color);
			g.fillRoundRect(cx-w/2, cy-9, w, 18, 10, 10);
			g.setColor(Color.WHITE);
			g.drawString(text, cx-length/2, cy+4);
		}
	}
}
