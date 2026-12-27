package gg.embertide.runelite.viewer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.Preferences;
import net.runelite.api.gameval.VarPlayerID;

/** Schedule the recorded game effects on the same client-thread clock as the scene and voice track. */
final class ReplaySounds
{
	private static final int MAX_PER_TICK = 8;
	private final List<Effect> effects = new ArrayList<>();
	private long seek = -1;
	private double last = -1;
	private int next;
	private boolean playing;

	private static final class Effect implements Recording.Timed
	{
		final double time;
		final int id;
		int x, y, plane, range = -1;

		Effect(double time, int id) { this.time = time; this.id = id; }
		@Override public double time() { return time; }

		boolean inRange(Recording recording)
		{
			if (range < 0) return true;
			Recording.Actor actor = recording.sceneAt(time).actors.get("player");
			Recording.Sample player = actor == null ? null : actor.sample(time);
			if (player == null || player.plane != plane) return false;
			double distance = Math.abs(player.x - (x + .5)) + Math.abs(player.y - (y + .5));
			return distance < range + 1;
		}
	}

	void add(JsonObject payload, double time)
	{
		if (effects.size() >= 100_000) return;
		int id = ReplayWorldEffects.integer(payload.get("sound"), 65535);
		if (id < 0) return;
		int delay = Math.max(0, ReplayWorldEffects.integer(payload.get("delay"), 65535));
		Effect effect = new Effect(time + delay * Constants.CLIENT_TICK_LENGTH / 1000.0, id);
		if (payload.has("at") || payload.has("range"))
		{
			if (!payload.has("at") || !payload.get("at").isJsonArray()) return;
			JsonArray at = payload.getAsJsonArray("at");
			if (at.size() != 3) return;
			effect.x = ReplayWorldEffects.integer(at.get(0), 65535);
			effect.y = ReplayWorldEffects.integer(at.get(1), 65535);
			effect.plane = ReplayWorldEffects.integer(at.get(2), 3);
			effect.range = ReplayWorldEffects.integer(payload.get("range"), 255);
			if (effect.x < 0 || effect.y < 0 || effect.plane < 0 || effect.range < 0) return;
		}
		effects.add(effect);
	}

	void finish() { effects.sort(Comparator.comparingDouble(Effect::time)); }
	boolean empty() { return effects.isEmpty(); }
	boolean playing() { return playing; }

	void sync(Client client, Recording recording, PlaybackClock clock, int percent)
	{
		if (empty()) return;
		double now = clock.time();
		int end = Recording.floor(effects, now) + 1;
		int start = next;
		// Drop skipped events on seek, while muted, or after a long stall. Loops start at zero again.
		if (clock.seekVersion() != seek) start = now == 0 ? 0 : end;
		else if (now < last) start = 0;
		seek = clock.seekVersion();
		last = now;
		next = end;
		if (percent <= 0 || !clock.playing() || start >= end) return;
		Preferences preferences = client.getPreferences();
		if (preferences == null || client.getVarpValue(VarPlayerID.OPTION_MASTER_VOLUME) <= 0) return;
		int live = preferences.getSoundEffectVolume();
		if (live <= 0) return;
		for (int i = Math.max(start, end - MAX_PER_TICK); i < end; i++)
		{
			Effect effect = effects.get(i);
			if (now - effect.time > .2 * clock.speed() || !effect.inRange(recording)) continue;
			int ceiling = effect.range < 0 ? live : Math.min(live, preferences.getAreaSoundEffectVolume());
			int level = ceiling * Math.min(100, percent) / 100;
			if (level <= 0) continue;
			try
			{
				// RuneLite's direct overload samples the live level synchronously. Its second
				// argument is only a fallback for a muted game. Scope attenuation to this
				// client-thread call so the live game never plays at the replay level.
				playing = true;
				if (level != live) preferences.setSoundEffectVolume(level);
				client.playSoundEffect(effect.id, 0);
			}
			catch (RuntimeException unavailable) { /* Missing effect in the current cache. */ }
			finally
			{
				playing = false;
				if (level != live) preferences.setSoundEffectVolume(live);
			}
		}
	}
}
