package gg.embertide.runelite;

import java.util.*;
import java.util.List;
import java.util.function.LongConsumer;
import lombok.RequiredArgsConstructor;
import net.runelite.api.*;
import net.runelite.api.gameval.VarbitID;

final class PvpKillCredits {
	private static final int LATE_TICKS = 3;

	@RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
	private static final class Death {
		final Player player;
		final long at;
		final int tick;
		final boolean targeted;
		boolean matched;
	}

	private static final Comparator<Death> BEST_MATCH = Comparator.comparing((Death d) -> d.targeted)
		.thenComparingInt(d -> d.tick).reversed();

	private final List<Death> deaths = new ArrayList<>();
	private long account = -1;
	private int world, display, kills, tick;
	private boolean ready, earlyCredit;

	void reset() {
		account = -1;
		ready = false;
		earlyCredit = false;
		deaths.clear();
	}

	void died(Actor actor, Player local, long at) {
		if (!ready || local == null || !(actor instanceof Player) || actor == local) return;
		for (var death : deaths) {
			if (death.player == actor) return;
		}
		deaths.add(new Death((Player) actor, at, tick, local.getInteracting() == actor));
	}

	void tick(Client client, LongConsumer confirmed) {
		long owner = client.getAccountHash();
		if (owner == -1 || client.getLocalPlayer() == null
			|| (client.getVarbitValue(VarbitID.INSIDE_WILDERNESS) != 1 && !client.getWorldType().contains(WorldType.PVP))) {
			reset();
			return;
		}
		int current = client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS);
		int toggle = client.getVarbitValue(VarbitID.KD_TOGGLE);
		if (owner != account || client.getWorld() != world || toggle != display || current < kills) {
			reset();
			account = owner;
			world = client.getWorld();
			display = toggle;
			kills = current;
			return;
		}
		int increase = current - kills;
		kills = current;
		if (!ready) {
			ready = increase == 0;
			return;
		}
		deaths.removeIf(death -> tick - death.tick > LATE_TICKS);
		tick++;
		if (increase == 0 && !earlyCredit) return;

		List<Death> candidates = new ArrayList<>();
		for (var death : deaths) { if (!death.matched) { candidates.add(death); } }

		if (increase > 1 && increase > candidates.size()) {
			reset();
			return;
		}
		int credits = increase + (earlyCredit ? 1 : 0);
		earlyCredit = increase > 0 && credits > candidates.size();
		if (candidates.size() > credits) {
			candidates.sort(BEST_MATCH);
			candidates = candidates.subList(0, credits);
			candidates.sort(Comparator.comparingLong(d -> d.at));
		}
		for (var death : candidates) {
			death.matched = true;
			confirmed.accept(death.at);
		}
	}
}
