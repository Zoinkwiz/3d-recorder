package gg.embertide.runelite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.WallObject;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import org.junit.Before;
import org.junit.Test;

/** Capture a changing object on its own tile, including the floor underneath a bridge. */
public class ObjectTransformTest
{
	private final Client client = mock(Client.class);
	private final WorldView view = mock(WorldView.class);
	private final Tile tile = mock(Tile.class);
	private final GameObject site = mock(GameObject.class);
	private final ObjectComposition definition = mock(ObjectComposition.class);
	private final List<JsonObject> rows = new ArrayList<>();
	private JsonObject bridgeBand;
	private long millis;
	private final List<JsonObject> emitted = new ArrayList<>();

	@Before
	public void setup()
	{
		Player player = mock(Player.class);
		when(client.getTopLevelWorldView()).thenReturn(view);
		when(client.getLocalPlayer()).thenReturn(player);
		when(player.getWorldLocation()).thenReturn(new WorldPoint(1384, 3274, 0));
		IndexedObjectSet<?> empty = mock(IndexedObjectSet.class);
		when(empty.iterator()).thenAnswer(call -> Collections.emptyIterator());
		doReturn(empty).when(view).npcs();
		doReturn(empty).when(view).players();
		when(view.getBaseX()).thenReturn(1385);
		when(view.getBaseY()).thenReturn(3274);
		Scene scene = mock(Scene.class);
		when(view.getScene()).thenReturn(scene);
		when(scene.getTiles()).thenReturn(new Tile[][][]{{{tile}}});
		when(tile.getWorldLocation()).thenReturn(new WorldPoint(1385, 3274, 0));
		when(site.getId()).thenReturn(57028);
		when(site.getConfig()).thenReturn(10 | 2 << 6);
		when(site.getSceneMinLocation()).thenReturn(new Point(0, 0));
		when(tile.getGameObjects()).thenReturn(new GameObject[]{site});
		when(client.getObjectDefinition(57028)).thenReturn(definition);
		when(definition.getImpostorIds()).thenReturn(new int[]{57064, 57065, 57066});
		show(57064);
	}

	private void show(int id)
	{
		ObjectComposition look = mock(ObjectComposition.class);
		when(look.getId()).thenReturn(id);
		when(definition.getImpostor()).thenReturn(look);
	}

	private OsrsCapture start(List<JsonObject> objects)
	{
		return start(objects, null);
	}

	private OsrsCapture start(List<JsonObject> objects, SceneSnapshot snapshot)
	{
		emitted.clear();
		EmbertideConfig config = mock(EmbertideConfig.class);
		when(config.fightNames()).thenReturn("");
		ClipBuffer clip = new ClipBuffer(row ->
		{
			emitted.add(row);
			if (RowTypes.OBJECT.equals(row.get("type").getAsString())) objects.add(row.deepCopy());
			if (RowTypes.GROUND.equals(row.get("type").getAsString()) && row.getAsJsonObject("payload").has("bridges"))
			{
				bridgeBand = row.getAsJsonObject("payload");
			}
		}, new Gson(), Runnable::run);
		OsrsCapture capture = new OsrsCapture(client, clip, config, "osrs:surface", "Me", 301, "series", 1, new HashMap<>(), 60);
		capture.session().clock(() -> millis * 1_000_000, Instant::now);
		capture.start();
		assertTrue(capture.tick(true, snapshot));
		return capture;
	}

	private JsonObject payload(String type)
	{
		return emitted.stream().filter(r -> r.get("type").getAsString().equals(type))
			.findFirst().orElseThrow().getAsJsonObject("payload");
	}

	@Test
	public void overlappingClipsReuseOnlyUnchangedGeometry()
	{
		var snapshot = new SceneSnapshot();
		var first = start(rows, snapshot);
		var terrain = payload(RowTypes.GROUND);
		var object = payload(RowTypes.OBJECT).getAsJsonArray("objects").get(0);
		var id = emitted.get(0).get("id").getAsString();
		var item = mock(TileItem.class);
		when(item.getId()).thenReturn(995);
		when(item.getQuantity()).thenReturn(400);
		when(tile.getGroundItems()).thenReturn(List.of(item));
		millis = 20000;
		var second = start(new ArrayList<>(), snapshot);
		assertSame(terrain, payload(RowTypes.GROUND));
		assertSame(object, payload(RowTypes.OBJECT).getAsJsonArray("objects").get(0));
		assertFalse(id.equals(emitted.get(0).get("id").getAsString()));
		assertEquals(400, payload("osrs.ground_items").getAsJsonArray("items").get(0).getAsJsonArray().get(4).getAsInt());

		show(57065);
		millis += 600;
		first.tick(false);
		emitted.clear();
		second.tick(false);
		assertEquals("despawned", payload(RowTypes.OBJECT).get("scope").getAsString());
		assertEquals(57064, object.getAsJsonObject().get("impostor_id").getAsInt());
		start(new ArrayList<>(), snapshot);
		assertEquals(57065, payload(RowTypes.OBJECT).getAsJsonArray("objects").get(0)
			.getAsJsonObject().get("impostor_id").getAsInt());
		when(tile.getGameObjects()).thenReturn(null);
		start(new ArrayList<>(), snapshot);
		assertFalse(emitted.stream().anyMatch(r -> RowTypes.OBJECT.equals(r.get("type").getAsString())));
	}

	@Test
	public void bridgeCoverageAndWorldBoundariesAreLocalToEachCapture()
	{
		bridge();
		var snapshot = new SceneSnapshot();
		start(rows, snapshot);
		var original = bridgeBand;
		when(tile.getBridge()).thenReturn(null);
		start(rows, snapshot);
		assertFalse(bridgeBand.has("bridge_objects"));
		assertTrue(original.has("bridge_objects"));
		assertSame(original.get("tiles"), bridgeBand.get("tiles"));
		when(view.getBaseX()).thenReturn(1450);
		start(rows, snapshot);
		assertEquals(1450, bridgeBand.get("base_x").getAsInt());
		assertNotSame(original.get("tiles"), bridgeBand.get("tiles"));
		var current = bridgeBand;
		when(client.getWorld()).thenReturn(303);
		start(rows, snapshot);
		assertNotSame(current.get("tiles"), bridgeBand.get("tiles"));
	}

	private static JsonObject object(JsonObject row, String scope, double seconds)
	{
		assertEquals(seconds, row.get("elapsed_s").getAsDouble(), .001);
		JsonObject payload = row.getAsJsonObject("payload");
		assertEquals(scope, payload.get("scope").getAsString());
		assertEquals(1, payload.getAsJsonArray("objects").size());
		return payload.getAsJsonArray("objects").get(0).getAsJsonObject();
	}

	@Test
	public void changingInPlaceKeepsTheOriginalTileAndIdentityInEachClip()
	{
		OsrsCapture first = start(rows);
		JsonObject initial = object(rows.get(0), "baseline", 0);
		assertEquals(57064, initial.get("impostor_id").getAsInt());
		millis = 600;
		show(57066);
		first.tick(false);
		first.tick(false);
		assertEquals(3, rows.size());
		JsonObject gone = object(rows.get(1), "despawned", .6);
		JsonObject built = object(rows.get(2), "spawned", .6);
		assertEquals(57066, built.remove("impostor_id").getAsInt());
		assertEquals(gone, built);
		initial.remove("impostor_id");
		assertEquals(initial, built);

		List<JsonObject> other = new ArrayList<>();
		OsrsCapture next = start(other);
		assertEquals(57066, object(other.get(0), "baseline", 0).get("impostor_id").getAsInt());
		millis = 1200;
		show(57065);
		first.tick(false);
		next.tick(false);
		assertEquals(57065, object(rows.get(4), "spawned", 1.2).get("impostor_id").getAsInt());
		assertEquals(57065, object(other.get(2), "spawned", .6).get("impostor_id").getAsInt());
	}

	@Test
	public void initiallyInvisibleWallCanAppearDisappearAndReturn()
	{
		WallObject wall = mock(WallObject.class);
		when(wall.getId()).thenReturn(57033);
		when(tile.getWallObject()).thenReturn(wall);
		when(client.getObjectDefinition(57033)).thenReturn(definition);
		when(client.getObjectDefinition(57028)).thenReturn(mock(ObjectComposition.class));
		when(definition.getImpostor()).thenReturn(null);
		OsrsCapture capture = start(rows);
		clearInvocations(client);
		millis = 600;
		show(57111);
		capture.tick(false);
		JsonObject visible = object(rows.get(2), "spawned", .6);
		assertEquals(57033, visible.get("id").getAsInt());
		assertEquals(1, visible.get("kind").getAsInt());
		assertEquals(57111, visible.get("impostor_id").getAsInt());
		millis = 1200;
		when(definition.getImpostor()).thenReturn(null);
		capture.tick(false);
		assertFalse(object(rows.get(4), "spawned", 1.2).has("impostor_id"));
		millis = 1800;
		show(57111);
		capture.tick(false);
		assertEquals(visible, object(rows.get(6), "spawned", 1.8));
		verify(client, never()).getObjectDefinition(57028);
	}

	@Test
	public void oneLookupRefreshesEveryLocationAndSceneChangesDropTheOldLocations()
	{
		OsrsCapture capture = start(rows);
		GameObject copy = mock(GameObject.class);
		when(copy.getId()).thenReturn(57028);
		when(copy.getConfig()).thenReturn(10);
		when(copy.getSceneMinLocation()).thenReturn(new Point(2, 0));
		millis = 600;
		show(57066);
		capture.objectChanged(tile, copy, true);
		capture.objectChanged(tile, site, true);
		capture.tick(false);
		assertEquals(4, rows.size());
		assertEquals(1387, object(rows.get(1), "spawned", .6).get("anchor_x").getAsInt());
		assertEquals(1385, object(rows.get(3), "spawned", .6).get("anchor_x").getAsInt());

		clearInvocations(client);
		millis = 1200;
		show(57065);
		capture.tick(false);
		verify(client).getObjectDefinition(57028);
		assertEquals(6, rows.size());
		for (int i = 4; i <= 5; i++)
		{
			JsonObject payload = rows.get(i).getAsJsonObject("payload");
			assertEquals(i == 4 ? "despawned" : "spawned", payload.get("scope").getAsString());
			assertEquals(2, payload.getAsJsonArray("objects").size());
		}
		capture.sceneChanged(view);
		millis = 1800;
		capture.tick(true);
		assertEquals(57065, object(rows.get(6), "baseline", 1.8).get("impostor_id").getAsInt());
		show(57064);
		millis = 2400;
		capture.tick(false);
		assertEquals(1385, object(rows.get(8), "spawned", 2.4).get("anchor_x").getAsInt());
	}

	@Test
	public void spawnDespawnAndRediscoveryOnlyWatchTheLoadedObjects()
	{
		when(tile.getGameObjects()).thenReturn(null);
		OsrsCapture capture = start(rows);
		capture.objectChanged(tile, site, true);
		millis = 600;
		show(57066);
		capture.tick(false);
		assertEquals(57066, object(rows.get(2), "spawned", .6).get("impostor_id").getAsInt());
		capture.objectChanged(tile, site, false);
		clearInvocations(client);
		show(57065);
		capture.tick(false);
		verify(client, never()).getObjectDefinition(57028);
		assertEquals(4, rows.size());

		when(tile.getGameObjects()).thenReturn(new GameObject[]{site});
		capture.tick(true);
		millis = 1200;
		show(57064);
		capture.tick(true);
		assertEquals(57064, object(rows.get(6), "spawned", 1.2).get("impostor_id").getAsInt());
		capture.tick(true);
		show(57065);
		capture.tick(false);
		assertEquals(57065, object(rows.get(8), "spawned", 1.2).get("impostor_id").getAsInt());
		when(view.getBaseX()).thenReturn(1489);
		when(tile.getGameObjects()).thenReturn(null);
		capture.tick(true);
		show(57066);
		capture.tick(false);
		assertEquals(9, rows.size());
	}

	private Tile bridge()
	{
		Tile below = mock(Tile.class);
		when(below.getWorldLocation()).thenReturn(new WorldPoint(1385, 3274, 0));
		when(below.getGameObjects()).thenReturn(new GameObject[]{site});
		when(tile.getBridge()).thenReturn(below);
		when(view.getTileSettings()).thenReturn(new byte[][][]{null, {{2}}});
		return below;
	}

	@Test
	public void linkedGroundWithoutSlotThreeKeepsBothFloorsAndTheirEventsSeparate() throws Exception
	{
		Tile below = bridge();
		OsrsCapture capture = start(rows);
		JsonArray objects = rows.get(0).getAsJsonObject("payload").getAsJsonArray("objects");
		assertEquals(2, objects.size());
		assertEquals(0, objects.get(0).getAsJsonObject().get("plane").getAsInt());
		assertEquals(3, objects.get(1).getAsJsonObject().get("plane").getAsInt());
		assertTrue(bridgeBand.get("bridge_objects").getAsBoolean());
		GroundRows.Sink sink = mock(GroundRows.Sink.class);
		GroundRows.read(bridgeBand, sink);
		verify(sink).bridge(1385, 3274, true);
		GroundRows.readDeck(bridgeBand, sink, GroundRows.SIZE, GroundRows.SIZE);
		verify(sink).bridge(0, 0, false);

		millis = 600;
		capture.objectChanged(below, site, true);
		capture.objectChanged(below, site, false);
		capture.objectChanged(below, site, false);
		capture.objectChanged(below, site, true);
		capture.objectChanged(tile, site, false);
		assertEquals(4, rows.size());
		assertEquals(3, object(rows.get(1), "despawned", .6).get("plane").getAsInt());
		assertEquals(3, object(rows.get(2), "spawned", .6).get("plane").getAsInt());
		assertEquals(0, object(rows.get(3), "despawned", .6).get("plane").getAsInt());
	}

	@Test
	public void duplicateLowerTileOnlyProducesOnePlacementAndIncompleteBandsAreNotMarked()
	{
		Tile below = bridge();
		when(tile.getGameObjects()).thenReturn(null);
		when(view.getScene().getTiles()).thenReturn(new Tile[][][]{{{tile}}, null, null, {{below}}});
		OsrsCapture capture = start(rows);
		assertEquals(3, object(rows.get(0), "baseline", 0).get("plane").getAsInt());
		assertTrue(bridgeBand.has("bridge_objects"));
		when(tile.getBridge()).thenReturn(null);
		capture.tick(true);
		assertEquals(1, rows.size());
		assertFalse(bridgeBand.has("bridge_objects"));
	}

	@Test
	public void unflaggedTilesKeepTheirActualUpperStoreyAndIgnoreTheBridgeLink()
	{
		bridge();
		when(view.getTileSettings()).thenReturn(null);
		Tile upper = mock(Tile.class);
		WallObject wall = mock(WallObject.class);
		when(wall.getId()).thenReturn(10645);
		when(upper.getWallObject()).thenReturn(wall);
		when(view.getScene().getTiles()).thenReturn(new Tile[][][]{{{tile}}, null, null, {{upper}}});
		start(rows);
		JsonArray objects = rows.get(0).getAsJsonObject("payload").getAsJsonArray("objects");
		assertEquals(2, objects.size());
		assertEquals(10645, objects.get(1).getAsJsonObject().get("id").getAsInt());
		assertEquals(3, objects.get(1).getAsJsonObject().get("plane").getAsInt());
		assertFalse(bridgeBand.has("bridge_objects"));
	}
}
