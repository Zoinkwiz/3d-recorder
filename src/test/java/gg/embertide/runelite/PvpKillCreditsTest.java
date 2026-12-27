package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.VarbitID;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mockito;

public class PvpKillCreditsTest
{
	private final Client client = mock(Client.class);
	private final Player me = mock(Player.class);
	private final Player opponent = mock(Player.class);
	private final PvpKillCredits credits = new PvpKillCredits();
	private final List<Long> confirmed = new ArrayList<>();

	@Before
	public void enter()
	{
		when(client.getLocalPlayer()).thenReturn(me);
		when(client.getAccountHash()).thenReturn(42L);
		when(client.getWorld()).thenReturn(301);
		when(client.getWorldType()).thenReturn(EnumSet.noneOf(WorldType.class));
		when(client.getVarbitValue(VarbitID.INSIDE_WILDERNESS)).thenReturn(1);
	}

	private void tick(int count)
	{
		when(client.getServerVarbitValue(VarbitID.KDR_TRANSMIT_KILLS)).thenReturn(count);
		credits.tick(client, confirmed::add);
	}

	@Test
	public void pvpHasAnIndependentWindowAndDoesNotDependOnRecordingBossKills()
	{
		assertFalse(mock(EmbertideConfig.class, Mockito.CALLS_REAL_METHODS).clipPvpKills());
		EmbertideConfig config = mock(EmbertideConfig.class);
		assertEquals(20, new ClipTriggers.Wanted(config).beforeSeconds(20));
		when(config.clipPvpKills()).thenReturn(true);
		ClipTriggers.Wanted wanted = new ClipTriggers.Wanted(config);
		assertTrue(wanted.hasTriggers());
		assertTrue(wanted.any());
		assertFalse(wanted.kills);
		assertEquals(300, wanted.beforeSeconds(20));
		assertEquals(600, wanted.beforeSeconds(600));
		ClipTriggers.Trigger pvp = new ClipTriggers.Trigger("pvp_kill", "PvP kill");
		assertEquals(300, pvp.beforeSeconds(20));
		assertEquals(300, pvp.beforeSeconds(600));
		assertTrue(pvp.separate());
		ClipTriggers.Trigger boss = new ClipTriggers.Trigger("kill", "Boss kill");
		assertEquals(20, boss.beforeSeconds(20));
		assertFalse(boss.separate());
	}

	@Test
	public void nearbyDeathsAssistsNpcKillsSelfDeathsAndStaleCreditsDoNotCount()
	{
		tick(7);
		tick(7);
		credits.died(me, me, 1);
		credits.died(mock(NPC.class), me, 2);
		tick(8);
		tick(8);
		credits.died(opponent, me, 3);
		for (int i = 0; i < 5; i++) { tick(8); }
		tick(9);
		assertTrue(confirmed.isEmpty());
	}

	@Test
	public void twoCloseCreditsKeepTheirDeathTimesEvenWhenBatchedAndRepeated()
	{
		tick(0);
		tick(0);
		credits.died(opponent, me, 100);
		credits.died(opponent, me, 101);
		tick(0);
		credits.died(mock(Player.class), me, 200);
		tick(2);
		tick(2);
		credits.died(mock(Player.class), me, 300);
		tick(3);
		assertEquals(List.of(100L, 200L, 300L), confirmed);
	}

	@Test
	public void repeatedDeathAfterCreditCannotTakeTheNextPlayersTimestamp()
	{
		tick(2);
		tick(2);
		credits.died(opponent, me, 10);
		tick(3);
		credits.died(opponent, me, 11);
		credits.died(mock(Player.class), me, 12);
		tick(4);
		assertEquals(List.of(10L, 12L), confirmed);
	}

	@Test
	public void preferThePlayersTargetWhenMultipleDeathsCompeteForOneCredit()
	{
		tick(5);
		tick(5);
		when(me.getInteracting()).thenReturn(opponent);
		credits.died(mock(Player.class), me, 10);
		credits.died(opponent, me, 11);
		tick(5);
		assertTrue(confirmed.isEmpty());
		credits.died(mock(Player.class), me, 12);
		tick(6);
		assertEquals(List.of(11L), confirmed);
	}

	@Test
	public void leavingTheWildernessOrDisablingClearsBothHalvesOfAPendingMatch()
	{
		tick(5);
		tick(5);
		credits.died(opponent, me, 10);
		when(client.getVarbitValue(VarbitID.INSIDE_WILDERNESS)).thenReturn(0);
		tick(5);
		when(client.getVarbitValue(VarbitID.INSIDE_WILDERNESS)).thenReturn(1);
		tick(6);
		tick(6);
		tick(7);
		credits.reset();
		tick(7);
		tick(7);
		credits.died(opponent, me, 20);
		tick(7);
		assertTrue(confirmed.isEmpty());
		credits.reset();
		tick(8);
		tick(8);
		credits.died(opponent, me, 30);
		tick(9);
		assertEquals(List.of(30L), confirmed);
	}

	@Test
	public void deathsInOneTickCanReceiveSeparateCredits()
	{
		tick(8);
		tick(8);
		credits.died(opponent, me, 10);
		credits.died(mock(Player.class), me, 11);
		tick(9);
		tick(10);
		assertEquals(List.of(10L, 11L), confirmed);
	}

	@Test
	public void pvpWorldCanSendCreditOneTickBeforeTheDeath()
	{
		when(client.getVarbitValue(VarbitID.INSIDE_WILDERNESS)).thenReturn(0);
		tick(0);
		tick(0);
		credits.died(opponent, me, 10);
		tick(1);
		when(client.getWorldType()).thenReturn(EnumSet.of(WorldType.PVP));
		tick(1);
		tick(1);
		tick(2);
		credits.died(opponent, me, 12);
		tick(2);
		assertEquals(List.of(12L), confirmed);
	}

	@Test
	public void loginResyncJumpsResetsAndAccountChangesDoNotCreateKills()
	{
		tick(0);
		credits.died(opponent, me, 1);
		tick(1);
		tick(1);
		credits.died(opponent, me, 2);
		tick(87);
		tick(87);
		tick(87);
		credits.died(opponent, me, 3);
		tick(0);
		tick(0);
		credits.died(opponent, me, 4);
		when(client.getAccountHash()).thenReturn(-1L);
		tick(1);
		when(client.getAccountHash()).thenReturn(42L);
		tick(1);
		tick(1);
		credits.died(opponent, me, 5);
		when(client.getAccountHash()).thenReturn(77L);
		tick(2);
		tick(2);
		credits.died(opponent, me, 6);
		when(client.getWorld()).thenReturn(303);
		tick(3);
		tick(3);
		credits.died(opponent, me, 7);
		when(client.getVarbitValue(VarbitID.KD_TOGGLE)).thenReturn(1);
		tick(4);
		tick(4);
		credits.died(opponent, me, 8);
		tick(5);
		assertEquals(List.of(8L), confirmed);
	}
}
