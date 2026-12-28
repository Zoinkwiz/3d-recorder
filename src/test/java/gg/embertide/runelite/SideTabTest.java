package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import org.junit.Before;
import org.junit.Test;

/** Side tabs switched with the F-keys, several times within one game tick. */
public class SideTabTest
{
	private static final int COMBAT = 0, INVENTORY = 3, TOP = 161;
	private final Client client = mock(Client.class);
	private final EmbertideConfig config = mock(EmbertideConfig.class);
	private final Player player = mock(Player.class);
	private final Recorder recorder = mock(Recorder.class);
	private final Widget combat = mock(Widget.class), inventory = mock(Widget.class);
	private final List<JsonObject> rows = new ArrayList<>();
	private long millis;
	private OsrsCapture capture;

	@Before
	public void start()
	{
		when(recorder.state()).thenReturn(Recorder.State.READY);
		when(recorder.open(any())).thenReturn(CompletableFuture.completedFuture(null));
		when(recorder.enqueue(any(), anyBoolean())).thenAnswer(call ->
		{
			rows.add(call.getArgument(0, JsonObject.class).deepCopy());
			return true;
		});
		when(config.fightNames()).thenReturn("");
		when(config.recordInterface()).thenReturn(true);
		when(config.recordClicks()).thenReturn(true);
		WorldView view = mock(WorldView.class);
		IndexedObjectSet<?> empty = mock(IndexedObjectSet.class);
		when(empty.iterator()).thenAnswer(call -> Collections.emptyIterator());
		doReturn(empty).when(view).npcs();
		doReturn(empty).when(view).players();
		when(client.getTopLevelWorldView()).thenReturn(view);
		when(client.getLocalPlayer()).thenReturn(player);
		when(player.getWorldLocation()).thenReturn(new WorldPoint(3200, 3200, 0));
		when(client.getTopLevelInterfaceId()).thenReturn(TOP);
		when(client.getWidget(TOP, 0)).thenReturn(combat);
		when(client.getWidget(TOP, 1)).thenReturn(inventory);
		when(combat.getType()).thenReturn(WidgetType.LAYER);
		when(inventory.getType()).thenReturn(WidgetType.LAYER);
		open(INVENTORY);
		capture = new OsrsCapture(client, recorder, config, "osrs:test", "Me", 301, "series", 1, new HashMap<>(), 600);
		capture.session().clock(() -> millis * 1_000_000, Instant::now);
		capture.start();
		capture.tick(true);
	}

	private void open(int tab)
	{
		when(client.getVarcIntValue(VarClientID.TOPLEVEL_PANEL)).thenReturn(tab);
		when(combat.isHidden()).thenReturn(tab != COMBAT);
		when(inventory.isHidden()).thenReturn(tab != INVENTORY);
	}

	private void clientTick()
	{
		millis += 20;
		capture.clientTick();
	}

	private List<JsonObject> payloads(String type)
	{
		return rows.stream().filter(row -> type.equals(row.get("type").getAsString()))
			.map(row -> row.getAsJsonObject("payload")).collect(Collectors.toList());
	}

	private List<Integer> tabs()
	{
		return payloads(InterfaceRows.LAYOUT).stream().map(row -> row.get("panel").getAsInt()).collect(Collectors.toList());
	}

	@Test
	public void aTabOpenedAndClosedBetweenTwoGameTicksIsRecordedWithWhatItDrew()
	{
		assertEquals(List.of(INVENTORY), tabs());
		rows.clear();
		clientTick();
		open(COMBAT);
		clientTick();
		MenuEntry spec = mock(MenuEntry.class);
		when(spec.getOption()).thenReturn("Use");
		when(spec.getType()).thenReturn(MenuAction.CC_OP);
		when(client.getMouseCanvasPosition()).thenReturn(new Point(600, 400));
		capture.click(spec, player);
		clientTick();
		open(INVENTORY);
		clientTick();
		millis += 520;
		capture.tick(false);

		assertEquals(List.of(COMBAT, INVENTORY), tabs());
		// The combat tab is up before the click made on it, and the widgets are swapped with it both times.
		List<String> order = rows.stream().map(row -> row.get("type").getAsString())
			.filter(type -> List.of(InterfaceRows.LAYOUT, WidgetRows.TYPE, "osrs.click").contains(type)).collect(Collectors.toList());
		assertEquals(List.of(InterfaceRows.LAYOUT, WidgetRows.TYPE, "osrs.click", InterfaceRows.LAYOUT, WidgetRows.TYPE), order);
		assertEquals(COMBAT, payloads("osrs.click").get(0).get("panel").getAsInt());
		List<String> drawn = payloads(WidgetRows.TYPE).stream().map(row -> row.getAsJsonArray("c").toString()).collect(Collectors.toList());
		assertEquals(List.of("[{\"k\":0,\"hidden\":false},{\"k\":1,\"hidden\":true}]", "[{\"k\":0,\"hidden\":true},{\"k\":1,\"hidden\":false}]"), drawn);
	}

	@Test
	public void theInterfaceIsNotReadBetweenGameTicksWhileTheTabStays()
	{
		clearInvocations(client);
		for (int i = 0; i < 29; i++) { clientTick(); }
		verify(client, never()).getWidget(anyInt(), anyInt());
		assertEquals(List.of(INVENTORY), tabs());
	}

	@Test
	public void recordingClicksAloneIncludesTheCanvasAtTheInstantOfTheClick()
	{
		rows.clear();
		when(config.recordInterface()).thenReturn(false);
		when(client.getCanvasWidth()).thenReturn(1280);
		when(client.getCanvasHeight()).thenReturn(720);
		when(client.getMouseCanvasPosition()).thenReturn(new Point(995, 610));
		MenuEntry spec = mock(MenuEntry.class);
		when(spec.getType()).thenReturn(MenuAction.CC_OP);
		capture.click(spec, player);
		var click = payloads("osrs.click").get(0);
		assertEquals("[995,610]", click.get("at").toString());
		assertEquals("[1280,720]", click.get("canvas").toString());
		assertEquals(List.of(), payloads(WidgetRows.TYPE));
	}

	@Test
	public void switchingOffClosesTheRecordedGroupsOnceWithoutReadingTheCurrentInterface()
	{
		rows.clear();
		when(config.recordInterface()).thenReturn(false);
		clearInvocations(client);
		clientTick();
		assertEquals(1, payloads(InterfaceRows.LAYOUT).size());
		millis += 600;
		capture.tick(false);
		clientTick();
		verify(client, never()).getWidget(anyInt(), anyInt());
		verify(client, never()).getComponentTable();
		verify(client, never()).getTopLevelInterfaceId();
		verify(client, never()).getItemContainer(anyInt());
		verify(client, never()).getVarcIntValue(VarClientID.TOPLEVEL_PANEL);
		assertEquals(List.of(), payloads(InterfaceRows.INVENTORY));
		assertEquals(1, payloads(InterfaceRows.LAYOUT).size());
		var closed = payloads(InterfaceRows.LAYOUT).get(0);
		assertEquals(Set.of("closed", "dimension"), closed.keySet());
		assertTrue(closed.get("closed").getAsBoolean());
		assertEquals(1, payloads(WidgetRows.TYPE).size());
		var group = payloads(WidgetRows.TYPE).get(0);
		assertEquals(Set.of("closed", "group", "dimension"), group.keySet());
		assertEquals(TOP, group.get("group").getAsInt());
		assertTrue(group.get("closed").getAsBoolean());

		rows.clear();
		when(config.recordInterface()).thenReturn(true);
		millis += 600;
		capture.tick(false);
		assertEquals(1, payloads(InterfaceRows.INVENTORY).size());
		assertEquals(List.of(INVENTORY), tabs());
		assertEquals(2, payloads(WidgetRows.TYPE).size());
		assertTrue(payloads(WidgetRows.TYPE).get(0).has("canvas"));
		assertTrue(payloads(WidgetRows.TYPE).get(1).get("whole").getAsBoolean());
	}
}
