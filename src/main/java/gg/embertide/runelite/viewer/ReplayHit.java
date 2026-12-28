package gg.embertide.runelite.viewer;

import com.google.gson.*;
import java.awt.*;
import java.util.List;
import net.runelite.api.HitsplatID;

final class ReplayHit implements Recording.Timed {
	private enum Kind {
		DAMAGE(new Color(164, 38, 37)), BLOCK(new Color(37, 75, 151)),
		HEAL(new Color(21, 111, 79)), OTHER(new Color(83, 78, 106));
		final Color color;
		Kind(Color color) { this.color = color; }
	}
	private final double start;
	final double end;
	private final int amount, health;
	private final Kind kind;

	private ReplayHit(double start, double duration, int amount, int health, Kind kind) {
		this.start = start;
		end = start + duration;
		this.amount = amount;
		this.health = health;
		this.kind = kind;
	}

	static ReplayHit read(double time, JsonObject payload) {
		int amount = ReplayWorldEffects.integer(payload.get("amount"), 65535);
		if (amount < 0) return null;
		var remaining = payload.get("hitsplat_remaining");
		double duration = remaining != null && remaining.isJsonPrimitive() && remaining.getAsJsonPrimitive().isNumber()
			? remaining.getAsDouble() : 1.2;
		if (!(duration > 0 && duration <= 10)) duration = 1.2;
		int type = ReplayWorldEffects.integer(payload.get("hitsplat_type"), 65535);
		int health = ReplayWorldEffects.integer(payload.get("health_ratio"), 65535);
		Kind kind;
		if (type == HitsplatID.HEAL) kind = Kind.HEAL;
		else if (amount == 0 || type == HitsplatID.BLOCK_ME || type == HitsplatID.BLOCK_OTHER) kind = Kind.BLOCK;
		else if (type < 0 || type == HitsplatID.POISON || type == HitsplatID.VENOM || type == HitsplatID.BLEED
			|| type == HitsplatID.BURN || (type >= HitsplatID.DAMAGE_ME && type <= HitsplatID.DAMAGE_OTHER_WHITE)
			|| (type >= HitsplatID.DAMAGE_MAX_ME && type <= HitsplatID.DAMAGE_MAX_ME_WHITE)) kind = Kind.DAMAGE;
		else kind = Kind.OTHER;
		return new ReplayHit(time, duration, amount, health, kind);
	}

	public double time() { return start; }
	boolean damage() { return kind == Kind.DAMAGE; }

	String readout() {
		String text = kind == Kind.BLOCK ? "Blocked" : damage() ? amount + " damage" : kind == Kind.HEAL ? "Healed " + amount : "Hit " + amount;
		return health < 0 ? text : text + " · " + health + " HP";
	}

	static void collect(List<Marker> out, List<ReplayHit> hits, ReplayActors.Figure figure, double time) {
		if (hits == null || out.size() >= 32) return;
		int last = Recording.floor(hits, time);
		var lifetime = Recording.at(figure.actor.presence, time);
		for (int i = last; i >= 0 && last - i < 4 && out.size() < 32; i--) {
			var hit = hits.get(i);
			if (lifetime != null && hit.start < lifetime.t) break;
			if (time < hit.end) out.add(new Marker(hit, figure.instance, last - i));
		}
	}

	private static final String[] PRAYER = {"Melee", "Range", "Magic", "Retribution", "Smite", "Redemption",
		"Range/Magic", "Range/Melee", "Magic/Melee", "All three", "Wrath", "Soul Split", "Deflect melee", "Deflect range", "Deflect magic"};
	private static final Color PRAYER_COLOR = new Color(24, 86, 95);

	static void prayer(List<Marker> out, List<Recording.Variant> track, ReplayActors.Figure figure, double time, int stack) {
		if (track == null || out.size() >= 32) return;
		var icon = Recording.at(track, time);
		if (icon == null || icon.id < 0) return;
		var lifetime = Recording.at(figure.actor.presence, time);
		if (lifetime != null && icon.t < lifetime.t) return;
		out.add(new Marker(PRAYER[icon.id], PRAYER_COLOR, figure.instance, Math.max(1, stack)));
	}

	static final class Marker {
		final String text;
		private final Color color;
		private final int slot;
		private final float x, y, height;
		private float[] screen;

		Marker(ReplayHit hit, FloatingFrame.Instance actor, int slot) {
			this((hit.kind == Kind.HEAL ? "+" : "") + hit.amount, hit.kind.color, actor, slot);
		}

		private Marker(String text, Color color, FloatingFrame.Instance actor, int slot) {
			this.text = text;
			this.color = color;
			this.slot = slot;
			x = actor.x*128;
			y = actor.y*128;
			height = actor.height + 100;
		}

		void project(ReplayRaster raster) { screen = raster.project(x, y, height); }

		void paint(Graphics2D g, int width, int height) {
			if (screen == null || screen[2] == 0) return;
			int cx = Math.round(screen[0]*width/ReplayRaster.WIDTH);
			int cy = Math.round(screen[1]*height/ReplayRaster.HEIGHT);
			if (cx < 0 || cy < 0 || cx >= width || cy >= height) return;
			int length = g.getFontMetrics().stringWidth(text);
			int w = Math.max(22, length + 10);
			cy -= slot*20;
			g.setColor(Color.BLACK);
			g.fillRoundRect(cx - w/2 - 1, cy - 10, w + 2, 20, 12, 12);
			g.setColor(color);
			g.fillRoundRect(cx - w/2, cy - 9, w, 18, 10, 10);
			g.setColor(Color.WHITE);
			g.drawString(text, cx - length/2, cy + 4);
		}
	}
}
