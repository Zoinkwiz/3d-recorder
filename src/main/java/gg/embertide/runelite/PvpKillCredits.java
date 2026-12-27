package gg.embertide.runelite;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.LongConsumer;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.VarbitID;

/**
 * Match the local player's server kill counter to deaths seen by RuneLite. Run once per game tick,
 * independent of how many recordings are open. No names, loot, chat or damage attribution are needed.
 */
final class PvpKillCredits
{
	// Allow for the counter and the death animation arriving on different ticks.
	private static final int LATE_TICKS = 3;

	private static final class Death
	{
		final Player player;
		final long at;
		final int tick;
		final boolean targeted;
		boolean matched;

		Death(Player player, long at, int tick, boolean targeted)
		{
			this.player = player;
			this.at = at;
			this.tick = tick;
			this.targeted = targeted;
		}
	}

	// Prefer the local player's target, then recent deaths. Equal ticks retain the order of the callbacks.
	private static final Comparator<Death> BEST_MATCH = Comparator.comparing((Death d) -> d.targeted)
		.thenComparingInt(d -> d.tick).reversed();

	private final List<Death> deaths = new ArrayList<>();
	private long account = -1;
	private int world, display, kills, tick;
	private boolean ready, earlyCredit;

	void reset()
	{
		account = -1;
		ready = false;
		earlyCredit = false;
		deaths.clear();
	}

	void died(Actor actor, Player local, long at)
	{
		if (!ready || local == null || !(actor instanceof Player) || actor == local) { return; }
		for (Death death : deaths)
		{
			if (death.player == actor) { return; }
		}
		deaths.add(new Death((Player) actor, at, tick, local.getInteracting() == actor));
	}

	void tick(Client client, LongConsumer confirmed)
	{
		long owner = client.getAccountHash();
		if (owner == -1 || client.getLocalPlayer() == null
			|| (client.getVarbitValue(VarbitID.INSIDE_WILDERNESS) != 1 && !client.getWorldType().contains(WorldType.PVP)))
		{
			reset();
			return;
		}
		int current = client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS);
		int toggle = client.getVarbitValue(VarbitID.KD_TOGGLE);
		if (owner != account || client.getWorld() != world || toggle != display || current < kills)
		{
			// Entering PvP, switching accounts, resetting K/D or changing the display can refresh the total.
			reset();
			account = owner;
			world = client.getWorld();
			display = toggle;
			kills = current;
			return;
		}
		int increase = current - kills;
		kills = current;
		if (!ready)
		{
			// Wait for two matching samples. Initial sync can arrive a tick after login.
			ready = increase == 0;
			return;
		}
		deaths.removeIf(death -> tick - death.tick > LATE_TICKS);
		tick++;
		if (increase == 0 && !earlyCredit) { return; }
		// Keep matched actors only until expiry so a repeated callback cannot consume another kill.
		List<Death> candidates = new ArrayList<>();
		for (Death death : deaths) { if (!death.matched) { candidates.add(death); } }
		// An unmatched single credit may precede its death by one tick. Larger jumps without
		// enough observed deaths are a resync. Never turn an account total into a run of saves.
		if (increase > 1 && increase > candidates.size())
		{
			reset();
			return;
		}
		int credits = increase + (earlyCredit ? 1 : 0);
		earlyCredit = increase > 0 && credits > candidates.size();
		if (candidates.size() > credits)
		{
			candidates.sort(BEST_MATCH);
			candidates = candidates.subList(0, credits);
			candidates.sort(Comparator.comparingLong(d -> d.at));
		}
		for (Death death : candidates)
		{
			death.matched = true;
			confirmed.accept(death.at);
		}
	}
}
