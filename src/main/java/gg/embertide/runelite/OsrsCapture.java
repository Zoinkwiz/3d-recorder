package gg.embertide.runelite;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.runelite.api.Actor;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.DecorativeObject;
import net.runelite.api.Deque;
import net.runelite.api.GameObject;
import net.runelite.api.GroundObject;
import net.runelite.api.GraphicsObject;
import net.runelite.api.HeadIcon;
import net.runelite.api.Hitsplat;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Point;
import net.runelite.api.Preferences;
import net.runelite.api.Projectile;
import net.runelite.api.Scene;
import net.runelite.api.Skill;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldEntityConfig;
import net.runelite.api.DynamicObject;
import net.runelite.api.Renderable;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

public final class OsrsCapture
{
	public static final String OSRS_PROFILE = "e4d.osrs/7";
	public static final int MAX_CELLS = 40_000;
	public static final int MAX_SURFACE_REGIONS = 160;
	public static final int MAX_SCENE_OBJECTS = 40_000;
	public static final int MAX_SCENE_ITEMS = 10_000;
	public static final int MAX_OBJECT_EVENTS = 50_000;
	public static final int MAX_POSES = 800_000;
	public static final int MAX_EVENTS = 10_000;
	public static final int MAX_NPC_ACTORS = 8192;
	public static final int MAX_PLAYER_ACTORS = 8192;
	public static final int TRACKED_PER_TICK = 1024;
	public static final int MAX_MOTION = 600_000;
	/** Boats written a scene, and objects a boat: a harbour full of other players' boats stays bounded. */
	static final int MAX_BOATS = 24, MAX_BOAT_OBJECTS = 512, MAX_BOAT_ROWS = 20_000;
	public static final int SNAPSHOT_CHUNK = 1024;
	public static final int OBJECT_CHUNK = 512;
	public static final double MAX_SECONDS = 1200;
	public static final double POSE_MAX_GAP_S = 1.2;
	static final String PLAYER = "player";
	private static final String PLAYER_COLOR = "#e8863a";
	private static final String NPC_COLOR = "#75b7b2";
	private static final String OTHER_PLAYER_COLOR = "#c9a8ff";
	private static final int KIND_GAME = 0;
	private static final int KIND_WALL = 1;
	private static final int KIND_GROUND = 2;
	private static final int KIND_DECORATIVE = 3;
	private static final double KILL_WINDOW = 60;
	private static final int MAX_GAME_MESSAGES = 5000;
	private static final int MAX_LOOT = 5000;
	private static final int MAX_LOOT_STACKS = 64;
	private static final int MAX_HITS = 200000;
	private static final int MAX_MOMENTS = 2000;
	// Camera rows land on every change, roughly ten a second while turning.
	private static final int MAX_CAMERA = 4_000_000;
	private static final int MAX_SPEECH = 600;
	/** Chatbox lines kept a part, with Record the game interface on. */
	private static final int MAX_CHATBOX = 4000;
	/** osrs.widgets rows a part; past it the part ends and the next opens whole. */
	static final int MAX_WIDGET_ROWS = 20_000;
	private static final double FIGHT_NOTE_GAP = 10;
	private static final double NEAR_DEATH_GAP = 30;

	private final Client client;
	private final Recorder recorder;
	private final MccrSession session;
	private final int radius;
	private int[][] ring;
	private final EmbertideConfig config;
	private List<Actor> crowdActors = Collections.emptyList();
	private final Set<Actor> presentActors = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Map<Actor, String> actorIds = new IdentityHashMap<>();
	private final String playerName;
	private final int world;
	private boolean instance;
	private int segment;
	private final Set<String> leftIds = new HashSet<>();
	private final LongMap<String> known = new LongMap<>();
	// Per baselined tile, the sorted signatures of the objects written for it; absent means empty.
	private final Map<Long, long[]> sceneObjects = new HashMap<>();
	// One lookup per changing definition each game tick, even when many tiles use it.
	private final Map<Integer, ChangingObject> changingObjects = new LinkedHashMap<>();
	private final Set<String> actors = new HashSet<>();
	private final Map<String, Integer> appearance = new HashMap<>();
	private final Map<String, Integer> shownNpc = new HashMap<>();
	private final Map<String, String> pseudonyms;
	private final String series;
	private final int part;
	private final double maxSeconds;
	private int poseCount;
	private int eventCount;
	private int objectCount;
	private int motionCount;
	private ClipMotion clipMotion;
	private int nextCrowdActor;
	private Integer skyColor;
	private final SceneSkybox sceneSkybox = new SceneSkybox();
	private int skyboxCount;
	private int chatboxCount;
	private final InterfaceRows interfaceRows = new InterfaceRows();
	private final WidgetRows widgetRows = new WidgetRows();
	private int widgetRowCount;
	private int environmentCount;
	private int graphicCount;
	private int projectileCount;
	private int clickCount;
	private int soundCount;
	private final int micTiming;
	private boolean hasMicrophone;
	/** Projectiles already written: RuneLite reports each one on every frame it moves. */
	private final Map<Projectile, Boolean> projectilesSeen = new WeakHashMap<>();
	private final Map<GraphicsObject, Integer> sceneGraphics = new IdentityHashMap<>();
	private final Map<GraphicsObject, Boolean> drawnGraphics = new IdentityHashMap<>();
	private final Map<String, long[]> lastMotion = new HashMap<>();
	/** Each boat's objects as last written, by its world view's id; present once its scene is written. */
	private final Map<Integer, String> boatScenes = new HashMap<>();
	/** Boats with an object spawned or despawned on deck since their scene was written. */
	private final Set<Integer> boatsChanged = new HashSet<>();
	/**
	 * Per boat, its deck objects that the client animates as it is told (a cannon fires, then rests), with the
	 * animation each was written with: asked each tick, since a change of animation is no spawn or despawn.
	 */
	private final Map<Integer, List<Object[]>> boatAnimated = new HashMap<>();
	/** Each boat's pose as last written: x, y in 1/1000 tile, the +x direction in 1/1000, plane. */
	private final Map<Integer, long[]> boatPoses = new HashMap<>();
	private int boatRows;
	private boolean cellLimit;
	private boolean sceneTruncated;
	private int objectEvents;
	private int npcActors;
	private int playerActors;
	private long lastPlayerCell = Long.MIN_VALUE;
	private int[] lastRegions = new int[0];
	private final Set<Integer> visitedRegions = new HashSet<>();
	private boolean instanceHeightsWritten;
	private volatile boolean recording;
	private volatile String reason = "";
	private volatile String statusLine = "Starting";
	private CompletableFuture<Void> finishing;
	private volatile double sealedAt = -1;
	private String account;
	private boolean armed;
	private final CompletableFuture<Void> opened = new CompletableFuture<>();
	private final Map<Skill, Integer> levels = new EnumMap<>(Skill.class);
	/** Throttled per NPC name. */
	private final Map<String, Double> fightNoted = new HashMap<>();
	/** Last hit on each actor, to attribute kills. */
	private final Map<String, Double> ownHits = new HashMap<>();
	private int gameMessageCount;
	private int lootCount;
	private String lastAttacker;
	private double lastAttackedAt = -1;
	private double lastNearDeathAt = -60;
	private int momentCount;
	private int hitCount;
	private double[] lastCamera;
	private int[] lastVitals;
	private int[] lastAudio;
	/** Per actor, the head icons last written: prayer, skull, then archive and sprite pairs. */
	private final Map<String, int[]> headIcons = new HashMap<>();
	private int headIconCount;
	private int[] lastBossHp;
	private String lastBossActor;
	private int bossHpCount;
	private int cameraCount;
	private int speechCount;
	private final Map<String, String> lastSaid = new HashMap<>();

	public OsrsCapture(Client client, Recorder recorder, EmbertideConfig config, String dimension, String playerName, int world,
		String series, int part, Map<String, String> pseudonyms, double maxSeconds)
	{
		this.client = client;
		this.recorder = recorder;
		this.series = series;
		this.part = part;
		this.pseudonyms = pseudonyms;
		this.maxSeconds = Math.max(60, Math.min(MAX_SECONDS, maxSeconds));
		this.session = new MccrSession(dimension, this.maxSeconds);
		this.radius = Math.max(4, Math.min(26, config.captureRadius()));
		this.micTiming = Math.min(1000, Math.max(-1000, config.micTiming()));
		this.config = config;
		this.playerName = playerName == null || playerName.isEmpty() ? "You" : playerName;
		this.world = world;
		this.instance = dimension.startsWith("osrs:instance:");
	}

	/** Opaque account key; null leaves the recording unattributed. */
	void account(String key)
	{
		account = key;
	}

	boolean belongsTo(String key)
	{
		return key != null && key.equals(account);
	}

	MccrSession session()
	{
		return session;
	}

	private String actorName(Actor actor)
	{
		if (actor == null || actor.getName() == null)
		{
			return "someone";
		}
		if (actor instanceof Player)
		{
			return pseudonym(actor.getName());
		}
		return Text.removeTags(actor.getName());
	}

	private void moment(String kind, String summary, double t)
	{
		if (!opened())
		{
			return;
		}
		if (momentCount >= MAX_MOMENTS) { stop("moment limit", true); return; }
		JsonObject payload = new JsonObject();
		payload.addProperty("kind", kind);
		payload.addProperty("summary", summary);
		payload.addProperty("dimension", session.dimension);
		JsonArray actors = new JsonArray();
		actors.add(PLAYER);
		payload.add("actors", actors);
		payload.add("observed_cause", JsonNull.INSTANCE);
		if (emit("world.event", t, payload, PLAYER))
		{
			momentCount++;
		}
	}

	public void hitsplat(Actor target, Hitsplat splat, Player me)
	{
		if (splat == null || !opened() || !eventActor(target, me))
		{
			return;
		}
		boolean mine = splat.isMine();
		double t = session.time();
		hit(target, splat.getAmount(), mine, me, t, splat.getHitsplatType(),
			Math.max(0, Math.min(500, splat.getDisappearsOnGameCycle() - client.getGameCycle())) / 50.0);
		if (target == me)
		{
			Actor attacker = attacker(me);
			lastAttacker = attacker != null && eventActor(attacker, me) ? actorName(attacker) : null;
			lastAttackedAt = t;
			int hp = client.getBoostedSkillLevel(Skill.HITPOINTS);
			int max = Math.max(1, client.getRealSkillLevel(Skill.HITPOINTS));
			if (hp * 4 <= max && t - lastNearDeathAt >= NEAR_DEATH_GAP)
			{
				lastNearDeathAt = t;
				JsonObject payload = new JsonObject();
				payload.addProperty("cause", lastAttacker == null ? "damage" : lastAttacker);
				payload.addProperty("health_remaining", hp);
				payload.addProperty("dimension", session.dimension);
				emit("player.near_death", t, payload, PLAYER);
			}
			return;
		}
		if (!mine)
		{
			return;
		}
		String hitId = actorId(target);
		if (hitId != null)
		{
			ownHits.put(hitId, t);
		}
		String name = actorName(target);
		Double noted = fightNoted.get(name);
		if (noted == null || t - noted >= FIGHT_NOTE_GAP)
		{
			fightNoted.put(name, t);
			moment("combat.fight", "Fighting " + name, t);
		}
	}

	/**
	 * Preserve observed health ratios and scales; omit unknown values (-1).
	 * Only the local player's health is available as exact hitpoints.
	 */
	private void hit(Actor target, int amount, boolean mine, Player me, double t, int type, double remaining)
	{
		String targetId = target == me ? PLAYER : actorId(target);
		if (targetId == null)
		{
			return;
		}
		if (hitCount >= MAX_HITS) { stop("hit limit", true); return; }
		JsonObject payload = new JsonObject();
		payload.addProperty("target", targetId);
		payload.addProperty("amount", Math.max(0, amount));
		if (type >= 0)
		{
			payload.addProperty("hitsplat_type", type);
			payload.addProperty("hitsplat_remaining", remaining);
			payload.addProperty("hitsplat_tint_disabled", client.getVarbitValue(VarbitID.HITSPLAT_TINT_DISABLED));
			payload.addProperty("hitsplat_maxhit_disabled", client.getVarbitValue(VarbitID.HITSPLAT_MAXHIT_DISABLED));
		}
		Actor attacker = mine || target != me ? null : attacker(me);
		String source = mine ? PLAYER : (attacker != null && eventActor(attacker, me) ? actorId(attacker) : null);
		if (source != null)
		{
			payload.addProperty("source", source);
		}
		int ratio = target.getHealthRatio();
		int scale = target.getHealthScale();
		if (target == me)
		{
			ratio = client.getBoostedSkillLevel(Skill.HITPOINTS);
			scale = Math.max(1, client.getRealSkillLevel(Skill.HITPOINTS));
		}
		if (ratio >= 0 && scale > 0)
		{
			payload.addProperty("health_ratio", ratio);
			payload.addProperty("health_scale", scale);
		}
		payload.addProperty("dimension", session.dimension);
		if (emit(RowTypes.HIT, t, payload, targetId))
		{
			hitCount++;
		}
	}

	/**
	 * A projectile once, when it is first seen: what flies (a spot animation), from whom or where,
	 * at whom or where, and the client cycles it leaves and lands on, with the heights and slope the
	 * client arcs it by. Cycles are 20 ms; they are written as seconds after the row.
	 */
	public void projectile(Projectile projectile, Player me)
	{
		if (!opened() || projectile == null || projectilesSeen.containsKey(projectile)) { return; }
		projectilesSeen.put(projectile, Boolean.TRUE);
		if (projectileCount >= MAX_EVENTS) { return; }
		double now = session.time();
		int cycle = client.getGameCycle();
		JsonObject payload = new JsonObject();
		payload.addProperty("graphic", projectile.getId());
		Actor source = projectile.getSourceActor(), target = projectile.getTargetActor();
		String sourceId = eventId(source, me), targetId = eventId(target, me);
		if (sourceId != null) { payload.addProperty("source", sourceId); }
		if (targetId != null) { payload.addProperty("target", targetId); }
		WorldPoint from = projectile.getSourcePoint(), to = projectile.getTargetPoint();
		if (from != null) { payload.add("from", point(from)); }
		if (to != null) { payload.add("to", point(to)); }
		// Seconds after this row's own time, so a joined recording that moves the row moves these with it.
		payload.addProperty("start_in", (projectile.getStartCycle() - cycle) * 0.02);
		payload.addProperty("end_in", (projectile.getEndCycle() - cycle) * 0.02);
		payload.addProperty("start_height", projectile.getStartHeight());
		payload.addProperty("end_height", projectile.getEndHeight());
		payload.addProperty("slope", projectile.getSlope());
		payload.addProperty("start_pos", projectile.getStartPos());
		payload.addProperty("dimension", session.dimension);
		if (emit("osrs.projectile", now, payload, sourceId == null ? PLAYER : sourceId)) { projectileCount++; }
	}

	/**
	 * A sound the client played: the effect id (index 4 of the cache), its delay as the client was
	 * told it, who made it when an actor did, and for an area sound the tile and range it carries.
	 */
	public void sound(int soundId, int delay, Actor source, Integer sceneX, Integer sceneY, Integer range, Player me)
	{
		if (!opened() || soundId < 0 || soundCount >= MAX_HITS) { return; }
		double now = session.time();
		JsonObject payload = new JsonObject();
		payload.addProperty("sound", soundId);
		payload.addProperty("delay", delay);
		String sourceId = eventId(source, me);
		if (sourceId != null) { payload.addProperty("source", sourceId); }
		if (sceneX != null && sceneY != null)
		{
			WorldView view = client.getTopLevelWorldView();
			payload.add("at", point(view.getBaseX() + sceneX, view.getBaseY() + sceneY, view.getPlane()));
			if (range != null) { payload.addProperty("range", range); }
		}
		payload.addProperty("dimension", session.dimension);
		if (emit("osrs.sound", now, payload, sourceId == null ? PLAYER : sourceId)) { soundCount++; }
	}

	/** The row goes at the current time. Its samples may predate other rows written since the last client tick. */
	void microphone(Microphone.Block block)
	{
		if (!opened()) { return; }
		JsonObject payload = block.forSession(session, micTiming, recorder instanceof ClipHistory);
		if (payload != null && emit(RowTypes.MICROPHONE, session.time(), payload, PLAYER)) { hasMicrophone = true; }
	}

	boolean hasMicrophone() { return hasMicrophone; }

	/** The id an event row names actor by, null when it is not recorded. */
	private String eventId(Actor actor, Player me)
	{
		return actor == null ? null : actor == me ? PLAYER : eventActor(actor, me) ? actorId(actor) : null;
	}

	private static JsonArray point(WorldPoint point)
	{
		return point(point.getX(), point.getY(), point.getPlane());
	}

	private static JsonArray point(int x, int y, int plane)
	{
		JsonArray at = new JsonArray();
		at.add(x);
		at.add(y);
		at.add(plane);
		return at;
	}

	public void actorDied(Actor actor, Player me)
	{
		if (!opened() || !eventActor(actor, me))
		{
			return;
		}
		double t = session.time();
		if (actor == me)
		{
			JsonObject payload = new JsonObject();
			payload.addProperty("cause", lastAttacker == null || t - lastAttackedAt > 30 ? "unknown" : lastAttacker);
			payload.addProperty("dimension", session.dimension);
			emit("player.death", t, payload, PLAYER);
			return;
		}
		String name = actorName(actor);
		String deadId = actorId(actor);
		if (deadId != null)
		{
			JsonObject payload = new JsonObject();
			payload.addProperty("target", deadId);
			payload.addProperty("dimension", session.dimension);
			emit("osrs.death", t, payload, deadId);
		}
		Double hitAt = deadId == null ? null : ownHits.remove(deadId);
		if (hitAt != null && t - hitAt <= KILL_WINDOW)
		{
			moment("combat.kill", "Killed " + name, t);
		}
	}

	public void statChanged(Skill skill, int level, int xp, int boosted)
	{
		if (!opened() || skill == null)
		{
			return;
		}
		double t = session.time();
		JsonObject stat = new JsonObject();
		stat.addProperty("skill", skill.name().toLowerCase(Locale.ROOT));
		stat.addProperty("level", level);
		stat.addProperty("xp", xp);
		stat.addProperty("boosted", boosted);
		stat.addProperty("dimension", session.dimension);
		emit("osrs.stat", t, stat, PLAYER);
		Integer before = levels.put(skill, level);
		if (before == null || level <= before)
		{
			return;
		}
		JsonObject payload = new JsonObject();
		payload.addProperty("advancement_id", "osrs:level:" + skill.name().toLowerCase(Locale.ROOT) + ":" + level);
		payload.addProperty("title", skill.getName() + " level " + level);
		payload.addProperty("dimension", session.dimension);
		emit("advancement", t, payload, PLAYER);
	}

	/** The player's clip key: the last lookBack seconds are a clip, so Studio finds it first. True once written. */
	public boolean clipMark(int lookBack)
	{
		if (!opened()) { return false; }
		JsonObject payload = new JsonObject();
		payload.addProperty("look_back_s", lookBack);
		payload.addProperty("tick", client.getTickCount());
		payload.addProperty("dimension", session.dimension);
		return emit("osrs.clip_mark", session.time(), payload, PLAYER);
	}

	/** A fight already under way when this part opens: its start is written with the part's first rows. */
	private String fightAtStart;
	private int fightAtStartNpc = -1;

	public void fightOnStart(String name, int npcId)
	{
		fightAtStart = name;
		fightAtStartNpc = npcId;
	}

	/** The start or end of a fight with one of the player's listed bosses, so Studio can jump to it. */
	public void fight(String name, int npcId, boolean start)
	{
		if (!opened() || name == null) { return; }
		JsonObject payload = new JsonObject();
		payload.addProperty("name", name);
		if (npcId >= 0) { payload.addProperty("npc_id", npcId); }
		payload.addProperty("phase", start ? "start" : "end");
		payload.addProperty("dimension", session.dimension);
		emit("osrs.fight", session.time(), payload, PLAYER);
	}

	public void gameMessage(GameMessages.Match match)
	{
		if (!opened() || !config.recordMoments() || match == null)
		{
			return;
		}
		if (gameMessageCount >= MAX_GAME_MESSAGES) { stop("game message limit", true); return; }
		JsonObject payload = new JsonObject();
		payload.addProperty("kind", match.kind);
		payload.add("fields", match.fields);
		payload.addProperty("dimension", session.dimension);
		if (emit("osrs.game_message", session.time(), payload, PLAYER))
		{
			gameMessageCount++;
		}
	}

	/** items: [item id, quantity, GE price each]; no source for players. */
	public void loot(String sourceKind, String sourceName, NPC npc, List<int[]> items)
	{
		if (!opened() || !config.recordMoments() || items == null || items.isEmpty())
		{
			return;
		}
		if (lootCount >= MAX_LOOT) { stop("loot limit", true); return; }
		String sourceActor = npc == null ? null : writtenId(npc);
		JsonObject payload = lootPayload(sourceKind, sourceName, npc == null ? -1 : npc.getId(), sourceActor, items);
		payload.addProperty("dimension", session.dimension);
		if (emit("osrs.loot", session.time(), payload, PLAYER))
		{
			lootCount++;
		}
	}

	static JsonObject lootPayload(String sourceKind, String sourceName, int npcId, String sourceActor, List<int[]> items)
	{
		JsonObject payload = new JsonObject();
		payload.addProperty("source_kind", sourceKind);
		if (sourceName != null && !"player".equals(sourceKind))
		{
			String name = Text.removeTags(sourceName).trim();
			payload.addProperty("source_name", name.length() > 64 ? name.substring(0, 64) : name);
		}
		if (npcId >= 0)
		{
			payload.addProperty("npc_id", npcId);
		}
		if (sourceActor != null)
		{
			payload.addProperty("source_actor", sourceActor);
		}
		JsonArray list = new JsonArray();
		long total = 0;
		for (int[] item : items)
		{
			if (item == null || item.length < 3 || item[1] <= 0)
			{
				continue;
			}
			long each = Math.max(0, item[2]);
			total += each * item[1];
			if (list.size() < MAX_LOOT_STACKS)
			{
				JsonArray entry = new JsonArray();
				entry.add(item[0]);
				entry.add(item[1]);
				entry.add(each);
				list.add(entry);
			}
		}
		payload.add("items", list);
		payload.addProperty("total_ge", total);
		return payload;
	}

	public void ownChat(String text, String name)
	{
		if (!opened() || !config.recordOwnChat() || text == null || text.trim().isEmpty())
		{
			return;
		}
		String line = text.trim();
		line = line.length() > 200 ? line.substring(0, 200) : line;
		if (line.equals(lastSaid.get(PLAYER))) { return; }
		if (speechCount >= MAX_SPEECH) { stop("speech limit", true); return; }
		JsonObject payload = new JsonObject();
		payload.addProperty("sender", name == null ? "You" : name);
		Player speaker = client.getLocalPlayer();
		payload.addProperty("overhead_remaining", speaker != null && speaker.getOverheadCycle() > 0 ? Math.min(500, speaker.getOverheadCycle()) / 50.0 : 3.0);
		payload.addProperty("text", line);
		payload.addProperty("dimension", session.dimension);
		if (emit("chat.message", session.time(), payload, PLAYER))
		{
			lastSaid.put(PLAYER, line);
			speechCount++;
		}
	}

	public void overhead(Actor actor, String text, Player me)
	{
		if (!opened() || !config.recordOverheadText() || !(actor instanceof NPC) || actor == me || text == null || !eventActor(actor, me))
		{
			return;
		}
		String line = text.trim();
		line = line.length() > 200 ? line.substring(0, 200) : line;
		if (line.isEmpty())
		{
			return;
		}
		String id = actorId(actor);
		if (id == null || line.equals(lastSaid.get(id)))
		{
			return;
		}
		if (speechCount >= MAX_SPEECH) { stop("speech limit", true); return; }
		lastSaid.put(id, line);
		JsonObject payload = new JsonObject();
		payload.addProperty("sender", actor.getName() == null ? "Someone" : Text.removeTags(actor.getName()));
		payload.addProperty("overhead_remaining", actor.getOverheadCycle() > 0 ? Math.min(500, actor.getOverheadCycle()) / 50.0 : 3.0);
		payload.addProperty("text", line);
		payload.addProperty("dimension", session.dimension);
		if (emit("chat.message", session.time(), payload, id))
		{
			speechCount++;
		}
	}

	/** The player's interface rows that changed since the last look, all of them as a part opens: each game tick, and at once when the side tab changes. */
	private void playerInterface(double t)
	{
		for (InterfaceRows.Row row : interfaceRows.changed(client))
		{
			row.payload.addProperty("dimension", session.dimension);
			if (!emit(row.type, t, row.payload, PLAYER)) { return; }
		}
		List<JsonObject> widgets = widgetRows.changed(client, this::pseudonym,
			name -> pseudonyms.get(Text.removeTags(name).toLowerCase(Locale.ROOT)));
		if (widgetRowCount + widgets.size() > MAX_WIDGET_ROWS) { stop("interface limit", true); return; }
		for (JsonObject row : widgets)
		{
			row.addProperty("dimension", session.dimension);
			if (!emit(WidgetRows.TYPE, t, row, PLAYER)) { return; }
			widgetRowCount++;
		}
	}

	/**
	 * A menu option the player chose, with Record your clicks on: what it was, on what, where on the canvas, and the game tick
	 * and client cycle. Never typed text; nothing while the bank PIN or another never-read screen is open. A player is named
	 * only by their recorded figure, and a target inside the chatbox, private chat or a social screen is left out.
	 */
	public void click(MenuEntry entry, Player me)
	{
		if (!opened() || !config.recordClicks() || entry == null || clickCount >= MAX_EVENTS || WidgetRows.secretOpen(client)) { return; }
		JsonObject payload = new JsonObject();
		payload.addProperty("option", Text.removeTags(entry.getOption() == null ? "" : entry.getOption()));
		MenuAction type = entry.getType();
		payload.addProperty("action", type == null ? "unknown" : type.name().toLowerCase(Locale.ROOT));
		Actor actor = entry.getActor();
		String actorId = eventId(actor, me);
		if (actorId != null) { payload.addProperty("actor", actorId); }
		Widget widget = entry.getWidget();
		int group = widget == null ? -1 : widget.getId() >>> 16;
		if (group >= 0) { payload.addProperty("group", group); }
		String target = entry.getTarget() == null ? "" : Text.removeTags(entry.getTarget()).trim();
		if (!(actor instanceof Player) && !WidgetRows.namesUnknownPlayers(group) && !target.isEmpty())
		{
			payload.addProperty("target", widgetRows.scrubLine(client, target, this::pseudonym,
				known -> pseudonyms.get(Text.removeTags(known).toLowerCase(Locale.ROOT))));
		}
		if (entry.getItemId() > 0) { payload.addProperty("item", entry.getItemId()); }
		if (type != null && type.name().startsWith("GAME_OBJECT")) { payload.addProperty("object", entry.getIdentifier()); }
		Point mouse = client.getMouseCanvasPosition();
		// Off the canvas (a scene reload, the pointer elsewhere) the client says -1, -1: no position then.
		if (mouse != null && mouse.getX() >= 0 && mouse.getY() >= 0) { payload.add("at", ints(new int[]{mouse.getX(), mouse.getY()})); }
		payload.addProperty("panel", client.getVarcIntValue(VarClientID.TOPLEVEL_PANEL));
		payload.addProperty("tick", client.getTickCount());
		payload.addProperty("cycle", client.getGameCycle());
		payload.addProperty("dimension", session.dimension);
		flushWalk();
		// Only the map's own view: a boat's scene tiles are the boat's, not the map's.
		WorldView view = client.getTopLevelWorldView();
		if (view == null || entry.getWorldViewId() != view.getId()) { emitClick(payload, session.time()); return; }
		int[] scene = clickedSceneTile(type, entry.getParam0(), entry.getParam1(), view.getSizeX(), view.getSizeY());
		if (scene != null) { payload.add("tile", point(view.getBaseX() + scene[0], view.getBaseY() + scene[1], view.getPlane())); }
		if (type == MenuAction.WALK)
		{
			// The client picks a walk's tile as it draws the next frame, so the click waits for its destination.
			pendingWalk = payload;
			pendingWalkTime = session.time();
			pendingWalkFrom = client.getLocalDestinationLocation();
			pendingWalkFrames = WALK_WAIT_FRAMES;
			return;
		}
		emitClick(payload, session.time());
	}

	/** Client frames a walk click waits for the client to set where the player walks to. */
	static final int WALK_WAIT_FRAMES = 5;
	private JsonObject pendingWalk;
	private double pendingWalkTime;
	private LocalPoint pendingWalkFrom;
	private int pendingWalkFrames;

	/**
	 * The scene tile a menu action names in its params, [x, y], for an object or a ground item; null for anything else,
	 * whose params are not a tile (a walk's are the pointer), or a tile outside the scene.
	 */
	static int[] clickedSceneTile(MenuAction type, int param0, int param1, int sizeX, int sizeY)
	{
		if (type == null) { return null; }
		String name = type.name();
		boolean tile = name.startsWith("GAME_OBJECT_") || name.startsWith("GROUND_ITEM_") || type == MenuAction.EXAMINE_OBJECT
			|| type == MenuAction.EXAMINE_ITEM_GROUND || type == MenuAction.WIDGET_TARGET_ON_GAME_OBJECT
			|| type == MenuAction.WIDGET_TARGET_ON_GROUND_ITEM;
		return tile && param0 >= 0 && param1 >= 0 && param0 < sizeX && param1 < sizeY ? new int[]{param0, param1} : null;
	}

	/** Writes a waiting walk click once the client set its destination, or after a few frames with what it has. */
	private void walkFrame()
	{
		if (pendingWalk == null) { return; }
		LocalPoint to = client.getLocalDestinationLocation();
		if (--pendingWalkFrames > 0 && (to == null || to.equals(pendingWalkFrom))) { return; }
		flushWalk();
	}

	private void flushWalk()
	{
		JsonObject payload = pendingWalk;
		if (payload == null) { return; }
		pendingWalk = null;
		WorldView view = client.getTopLevelWorldView();
		LocalPoint to = client.getLocalDestinationLocation();
		if (view != null && to != null && to.getWorldView() == view.getId())
		{
			WorldPoint tile = WorldPoint.fromLocal(view, to.getX(), to.getY(), view.getPlane());
			payload.add("tile", point(tile));
		}
		emitClick(payload, pendingWalkTime);
	}

	private void emitClick(JsonObject payload, double t)
	{
		if (emit("osrs.click", t, payload, PLAYER)) { clickCount++; }
	}

	/** A chatbox line, with Record the game interface on; only the kinds InterfaceRows keeps, never another player's. */
	public void chatbox(ChatMessageType type, String name, String message, boolean own)
	{
		if (!opened() || !config.recordInterface() || chatboxCount >= MAX_CHATBOX) { return; }
		JsonObject line = InterfaceRows.chatLine(type, name, message, own, config.recordOwnChat());
		if (line == null) { return; }
		// A game message or an NPC's line can name a player: the player's own name reads You, others their stand-in or nothing.
		line.addProperty("text", widgetRows.scrubLine(client, line.get("text").getAsString(), this::pseudonym,
			known -> pseudonyms.get(Text.removeTags(known).toLowerCase(Locale.ROOT))));
		line.addProperty("dimension", session.dimension);
		if (emit(InterfaceRows.CHATBOX, session.time(), line, PLAYER)) { chatboxCount++; }
	}

	/** Likeliest attacker of the player, or null if ambiguous. */
	private Actor attacker(Player me)
	{
		return likelyAttacker(me, me.getInteracting(), presentActors, Actor::getInteracting);
	}

	static <A> A likelyAttacker(A me, A mine, Iterable<? extends A> present, Function<A, ?> interacting)
	{
		if (mine != null && interacting.apply(mine) == me)
		{
			return mine;
		}
		A only = null;
		for (A actor : present)
		{
			if (actor != me && interacting.apply(actor) == me)
			{
				if (only != null)
				{
					return null;
				}
				only = actor;
			}
		}
		return only != null ? only : mine;
	}

	private String interactingId(Actor actor, Player me)
	{
		Actor target = actor.getInteracting();
		return target == null ? null : target == me ? PLAYER : writtenId(target);
	}

	/** The actor's id once its presence is written, else null. */
	private String writtenId(Actor actor)
	{
		String id = actorIds.get(actor);
		return id != null && actors.contains(id) ? id : null;
	}

	private boolean eligible(Actor actor, Player me)
	{
		if (actor == null || me == null) { return false; }
		if (actor == me) { return true; }
		WorldView view = client.getTopLevelWorldView();
		seeBoats(view);
		WorldPoint at = onMap(me);
		return view != null && at != null && tracked(actor, config.trackNpcs(), config.trackPlayers())
			&& new Bounds(view, at).holds(onMap(actor));
	}

	/** Whether the settings record this kind of actor. */
	private static boolean tracked(Actor actor, boolean npcs, boolean players)
	{
		return (actor instanceof NPC && npcs) || (actor instanceof Player && players && actor.getName() != null);
	}

	/** The loaded scene and the player's plane, read once for a pass over the actors. */
	private static final class Bounds
	{
		final int baseX, baseY, sizeX, sizeY, plane;

		Bounds(WorldView view, WorldPoint at)
		{
			baseX = view.getBaseX();
			baseY = view.getBaseY();
			sizeX = view.getSizeX();
			sizeY = view.getSizeY();
			plane = at.getPlane();
		}

		/** In the loaded scene on the player's plane; not an on-screen check. */
		boolean holds(WorldPoint here)
		{
			return here != null && SceneMapper.inScene(baseX, baseY, sizeX, sizeY, plane, here.getX(), here.getY(), here.getPlane());
		}
	}

	/** Event actors must have a presence and initial pose before they are referenced. */
	private boolean eventActor(Actor actor, Player me)
	{
		if (!eligible(actor, me)) { return false; }
		if (actor == me) { return true; }
		String id = actorId(actor);
		if (actors.contains(id)) { return true; }
		double t = session.time();
		int npcId = -1;
		if (actor instanceof NPC)
		{
			NPC npc = (NPC) actor;
			npcId = npc.getId();
			if (!announce(id, actorName(npc), NPC_COLOR, "npc", npcId, shownNpcId(npc), npc.getCombatLevel(), t)) { return false; }
			npcVariant(npc, id, t);
		}
		else
		{
			if (!announce(id, pseudonym(actor.getName()), OTHER_PLAYER_COLOR, "player", -1, -1, -1, t)) { return false; }
			appearance((Player) actor, id, t);
		}
		pose(client.getTopLevelWorldView(), actor, id, onMap(actor), t, false, npcId);
		return recording;
	}

	private String actorId(Actor actor)
	{
		return actor instanceof NPC ? npcActorId((NPC) actor) : actor instanceof Player ? idOf(actor) : null;
	}

	public boolean recording()
	{
		return recording;
	}

	/** Recording, past its first scene. */
	public boolean opened()
	{
		return recording && !armed;
	}

	public String reason()
	{
		return reason;
	}

	public Recorder recorder()
	{
		return recorder;
	}

	public String status()
	{
		return statusLine;
	}

	public double seconds()
	{
		return sealedAt >= 0 ? sealedAt : armed ? 0 : session.time();
	}

	public int part()
	{
		return part;
	}

	public CompletableFuture<Void> start()
	{
		recording = true;
		armed = true;
		statusLine = "Waiting for the next game tick";
		return opened;
	}

	private void open()
	{
		armed = false;
		seedLevels();
		session.rebase();
		recorder.open(header()).whenComplete((v, error) ->
		{
			if (error != null)
			{
				opened.completeExceptionally(error);
			}
			else
			{
				opened.complete(null);
			}
		});
		JsonObject payload = new JsonObject();
		payload.addProperty("scope", "recording");
		payload.addProperty("dimension", session.dimension);
		emit("mccr.capture_start", session.time(), payload, PLAYER);
		statusLine = "Recording";
	}

	/** Seed real levels so a part's first stat change can count as a level-up. */
	private void seedLevels()
	{
		if (client.getRealSkillLevel(Skill.HITPOINTS) < 10)
		{
			return;
		}
		for (Skill skill : Skill.values())
		{
			// The total level is not a skill with a level of its own.
			if ("OVERALL".equals(skill.name()))
			{
				continue;
			}
			levels.put(skill, client.getRealSkillLevel(skill));
		}
	}

	/**
	 * Emit a scene boundary and reset coordinate-dependent baselines without closing the file.
	 * Mark actors as left so replay cannot interpolate between different scene spaces.
	 */
	public void sceneChanged(WorldView view)
	{
		String dimension = SceneIdentity.of(view).dimension();
		if (armed || !recording)
		{
			session.dimension = dimension;
			instance = view != null && view.isInstance();
			return;
		}
		double t = session.time();
		for (String id : new HashSet<>(actorIds.values()))
		{
			if (!lifecycle(id, "left", t)) { return; }
			leftIds.add(id);
		}
		presentActors.clear();
		actorIds.clear();
		ownHits.clear();
		known.clear();
		sceneObjects.clear();
		changingObjects.clear();
		boatScenes.clear();
		boatsChanged.clear();
		boatPoses.clear();
		boatAnimated.clear();
		visitedRegions.clear();
		lastRegions = new int[0];
		lastPlayerCell = Long.MIN_VALUE;
		instanceHeightsWritten = false;
		session.dimension = dimension;
		instance = view != null && view.isInstance();
		segment++;
		JsonObject scene = new JsonObject();
		scene.addProperty("dimension", dimension);
		scene.addProperty("reset", true);
		scene.addProperty("segment", segment);
		scene.addProperty("instance", instance);
		scene.addProperty("world_number", client.getWorld());
		emit(RowTypes.SCENE, t, scene, PLAYER);
	}

	public void actorSpawned(Actor actor) { if (actor != null) { presentActors.add(actor); } }

	public void actorDespawned(Actor actor)
	{
		presentActors.remove(actor);
		String id = actorIds.remove(actor);
		if (opened() && id != null && leftIds.add(id))
		{
			lifecycle(id, "left", session.time());
		}
	}

	private boolean lifecycle(String id, String state, double t)
	{
		JsonObject payload = new JsonObject();
		payload.addProperty("actor_id", id);
		payload.addProperty("state", state);
		payload.addProperty("dimension", session.dimension);
		return emit(RowTypes.LIFECYCLE, t, payload, id);
	}

	public void loading(boolean active)
	{
		if (!opened()) { return; }
		JsonObject payload = new JsonObject();
		payload.addProperty("active", active);
		emit("mccr.loading", session.time(), payload, PLAYER);
	}

	/** Marks the scene as fully written: every object and ground item in the loaded scene, this tick. */
	private JsonObject sceneLoaded(int tick, int baseX, int baseY, WorldPoint at, int cells, int[] scene, int npcs, int players)
	{
		JsonObject payload = new JsonObject();
		payload.addProperty("tick", tick);
		payload.addProperty("base_x", baseX);
		payload.addProperty("base_y", baseY);
		payload.addProperty("region", at.getRegionID());
		payload.addProperty("scope", "scene");
		payload.addProperty("size", Constants.SCENE_SIZE);
		JsonArray planes = new JsonArray();
		for (int p = 0; p < Constants.MAX_Z; p++) { planes.add(p); }
		payload.add("planes", planes);
		payload.addProperty("radius", radius);
		JsonObject counts = new JsonObject();
		counts.addProperty("cells", cells);
		counts.addProperty("objects", scene[0]);
		counts.addProperty("removed", scene[1]);
		counts.addProperty("items", scene[2]);
		counts.addProperty("npcs", npcs);
		counts.addProperty("players", players);
		payload.add("counts", counts);
		if (scene[3] != 0) { payload.addProperty("truncated", true); }
		payload.addProperty("dimension", session.dimension);
		return payload;
	}

	public void gameState(String state)
	{
		if (!opened()) { return; }
		JsonObject payload = new JsonObject();
		payload.addProperty("state", state);
		payload.addProperty("tick", client.getTickCount());
		payload.addProperty("dimension", session.dimension);
		emit("osrs.game_state", session.time(), payload, PLAYER);
	}

	private void seedActors(WorldView view)
	{
		presentActors.clear();
		actorIds.clear();
		for (NPC npc : view.npcs()) { actorSpawned(npc); }
		for (Player player : view.players()) { actorSpawned(player); }
		// The crew of a Sailing boat live in the boat's own world view, not the map's, and a scene load
		// does not spawn them again, so they are seeded from each boat's view.
		if (boats)
		{
			for (WorldEntity entity : view.worldEntities())
			{
				WorldView own = entity == null ? null : entity.getWorldView();
				if (own != null) { seedBoatActors(own); }
			}
		}
	}

	private void seedBoatActors(WorldView own)
	{
		IndexedObjectSet<? extends NPC> npcs = own.npcs();
		IndexedObjectSet<? extends Player> players = own.players();
		if (npcs != null) { for (NPC npc : npcs) { actorSpawned(npc); } }
		if (players != null) { for (Player player : players) { actorSpawned(player); } }
	}

	JsonObject header()
	{
		JsonObject header = new JsonObject();
		header.addProperty("type", RowTypes.HEADER);
		header.addProperty("format", MccrSession.FORMAT);
		header.addProperty("profile", MccrSession.PROFILE);
		header.addProperty("schema", "MCCR rows + " + MccrSession.PROFILE + " + " + OSRS_PROFILE);
		header.addProperty("game", MccrSession.GAME);
		if (account != null)
		{
			JsonObject source = new JsonObject();
			source.addProperty("account", account);
			header.add("source", source);
		}
		header.addProperty("place_id", "local:osrs:world:" + world + ":" + session.dimension);
		String started = session.capturedAt.toString();
		header.addProperty("day", started.substring(0, 10));
		header.addProperty("started_at", started);
		header.addProperty("recorder", MccrSession.RECORDER);
		JsonObject worldInfo = new JsonObject();
		worldInfo.add("seed", JsonNull.INSTANCE);
		worldInfo.add("gen_version", JsonNull.INSTANCE);
		worldInfo.add("server_version", JsonNull.INSTANCE);
		worldInfo.add("client_versions", JsonNull.INSTANCE);
		worldInfo.addProperty("revision", client.getRevision());
		worldInfo.addProperty("world_number", world);
		header.add("world", worldInfo);
		JsonObject spatial = new JsonObject();
		spatial.addProperty("dimension", session.dimension);
		spatial.addProperty("axes", "x-east,y-up,z-south");
		spatial.addProperty("units", "tile");
		spatial.addProperty("coverage", "observed-cells");
		spatial.addProperty("authority", "local-client-observation");
		spatial.addProperty("pose_max_gap_s", POSE_MAX_GAP_S);
		spatial.addProperty("elevation", "y = plane * " + SceneMapper.PLANE_HEIGHT
			+ " + clamp(round(-tileHeight / " + SceneMapper.LOCAL_TILE_SIZE + "), 0, " + (SceneMapper.PLANE_HEIGHT - 1) + ")");
		header.add("spatial", spatial);
		JsonObject osrs = new JsonObject();
		osrs.addProperty("profile", OSRS_PROFILE);
		osrs.addProperty("cache_revision", client.getRevision());
		osrs.addProperty("world_number", world);
		osrs.addProperty("instance", instance);
		osrs.addProperty("coordinates", "game world tiles: x east, y north, plane; in an instance the scene's own coordinates");
		osrs.addProperty("records", "osrs.region on each scene load; osrs.object baselines of the whole loaded scene on all planes at each scene load (only what changed for tiles already written), "
			+ "and transitions anywhere in the loaded scene, with id, kind, type and orientation from the object config, a game object once, on its anchor tile; "
			+ "a change of impostor_id replaces the old appearance with a despawn and spawn on the same game tick; "
			+ "osrs.ground_items [x, y, plane, id, quantity], scope scene (replacing the box it names), baseline, spawned or despawned; "
			+ "osrs.appearance for players; every player.position carries osrs.{npc_id, orientation, animation, pose_animation, animation_frame, graphic}; "
			+ "osrs.motion on the 20 ms client tick (crowd positions may be spaced out in busy clips) with the visible state of nearby actors as [id, x, y, plane, orientation, animation, frame, pose_animation], x and y in fractional tiles, only when changed; "
			+ "osrs.camera independently sampled as [x, y, height, yaw, pitch, scale, viewport_width, viewport_height], from the camera the game is drawn with (the floating-point one under a GPU renderer), yaw and pitch in 2048 units a turn; "
			+ "osrs.poses batches game-tick poses including slot, appearance and animation fields; osrs.hit and osrs.death for enabled actor categories; "
			+ "osrs.scene_loaded once the whole scene is written on a scene load, the same tick; osrs.game_state on login state changes; "
			+ "osrs.region includes instance_template_chunks; osrs.instance_heights stores each plane's actual scene corner heights for instanced cache reconstruction; "
			+ "osrs.ground on each scene load, the loaded scene's ground as the client built it, one row per map plane (bridges keep their own plane) and band of scene columns: "
			+ "{base_x, base_y, plane, x, columns, tiles, heights, bridges on plane 1}, tiles a column of " + GroundRows.SIZE + " per scene column from x, each 0 for none, "
			+ "a paint [sw, se - sw, ne - sw, nw - sw] with a fifth texture if it has one, or a shaped tile [-shape, rotation, then colour a, b - a, c - a and texture per face], colours as the client's HSL with 12345678 for hidden; "
			+ "heights the plane's corner heights for scene columns x to x + columns, each column its first then each corner's difference from the one before; bridges [x, y, ...] the scene tiles whose floors draw one plane down; "
			+ "bridge_objects on a plane 1 band marks complete lower object coverage in display slot 3 under its bridges; "
			+ "osrs.poses entries end with the id of the actor each one is targeting (\"player\" for the local player) or null, and player.position carries osrs.interacting the same way; "
			+ "with drops and milestones on, osrs.loot {source_kind, source_name, npc_id, source_actor, items [[item_id, quantity, ge_each]], total_ge} per loot received "
			+ "and osrs.game_message {kind, fields} for a closed list of the game's own milestone messages, never their text; "
			+ "osrs.projectile {graphic, source, target, from, to, start_in, end_in, start_height, end_height, slope, start_pos} once per projectile, times in seconds after the row; "
			+ "osrs.sound {sound, delay, source, at, range} for every sound effect the client played, at [x, y, plane] with range for an area sound; "
			+ "optional osrs.microphone {start_s, pcm16le, timing_ms} for review, time of the first sample in seconds (includes any timing_ms adjustment) and Base64 signed 16-bit little-endian mono PCM at 16000 Hz; "
			+ "osrs.audio {master, sounds, area_sounds} at the start and on any change, the game's volumes from 0 to 100: "
			+ "the client plays no sound effect while round(127 x sounds/100 x master/100) is 0 and no area sound while the same with area_sounds is 0, "
			+ "so a volume of 0, or two whose product is under 40, leaves no osrs.sound row; "
			+ "osrs.head_icons {icons [[actor, prayer, skull, archive, sprite, ...]]} for the actors whose head icons changed that tick, "
			+ "each entry the actor's whole set until its next entry, scene changes included, and none at the start of a part: "
			+ "prayer is the frame of sprite 440 (headicons_prayer, 0 to 14) and skull the frame of sprite 439 (headicons_pk), -1 for none, players only; "
			+ "an NPC's head icons follow as sprite archive and frame pairs; "
			+ "osrs.boss_hp {shown, npc_id, hp, max, boss, markers, actor} on any change from the first tick the client's HP bar at the top of the screen is shown or its max is above 0: "
			+ "npc_id the NPC type it is for or -1, boss true for the boss layout, markers its four marker lines (lower threshold, upper threshold, then two more) "
			+ "each at hp = value - 1 and 0 for none, actor the recorded actor when it is the player's target or the only NPC of that type in the picture");
		osrs.addProperty("baseline", "The static world is the cache's own map at cache_revision; recorded objects override it where they differ.");
		if (config.recordInterface())
		{
			osrs.addProperty("interface", "The player's own interface, recorded because Record the game interface is on; each at its change, looked for every game tick and at once when the side tab changes, and whole as a part opens: "
				+ "osrs.inventory {items: 28 [item id, quantity], [-1, 0] empty}; osrs.equipment {slots: 14 [item id, quantity] by equipment slot}; "
				+ "osrs.prayers {active: prayer names, quick: quick-prayers on}; osrs.spellbook {book: the SPELLBOOK varbit}; "
				+ "osrs.interface {resizable, stones: RESIZABLE_STONE_ARRANGEMENT, panel: the open side tab (TOPLEVEL_PANEL), minimap_zoom}; "
				+ "osrs.chatbox {kind: game|npc|examine|own, type, name for an NPC, text as the game sent it, a player's name in it replaced as in osrs.widgets} for game messages, NPC dialogue, examines and the player's own public chat, "
				+ "at most " + MAX_CHATBOX + " lines a part. "
				+ "osrs.widgets: every open interface, the bank included, drawn as the client laid it out. A row is {canvas: [width, height], resizable, rel: true, positions are relative} when the "
				+ "client's canvas changes, or one interface group: {group, whole: its first row in a part (then parent: the packed component it is mounted in "
				+ "or -1 for the top level, mode: its modal mode, withheld: open only, nothing inside, no_text: its text left out, capped: cut at "
				+ WidgetRows.MAX_STATIC + " components or " + WidgetRows.MAX_DYNAMIC + " script-made children), c: components, more: the group goes on in the "
				+ "next row, closed: true when it closes}. A component is group:k[:d] {k: its index in the group, d: the index of a script-made child under "
				+ "component k, gone: removed, type: widget type (written whole), parent: index of its parent in the group or -1, hidden: it or a parent is hidden, "
				+ "at: [x, y, width, height] as laid out, x and y relative to its parent's content: its canvas position is its parent's canvas position "
				+ "minus the parent's scroll plus at; a script-made child's parent is component k; with parent -1 it is the component the group is mounted "
				+ "in, whose scroll is not taken off, or the canvas for the top level; scroll: [x, y] on a layer that scrolls (absent [0, 0]), "
				+ "color, alpha (0 opaque to 255 clear), filled, font, "
				+ "align: [x, y, line height], shadow, sprite, tile, flip: [horizontal, vertical], item: [id, quantity, quantity mode], model: [id, type], "
				+ "anim, zoom, rot: [x, y, z], text}; each field only on the types that draw it. In a whole entry an absent field is empty "
				+ "(false, 0, -1 for parent, font, sprite, item, model and anim, \"\" for text); after it only changed fields appear. "
				+ "Sprites, fonts and item icons come from the cache. At most " + WidgetRows.PER_ROW + " components a row, "
				+ WidgetRows.ROWS_PER_TICK + " rows a tick, " + WidgetRows.MAX_TEXT + " characters of text, " + MAX_WIDGET_ROWS + " rows a part (interface limit). "
				+ "Never written: the bank PIN, welcome, name entry and report screens, typed input, the chatbox and private chat (open only), "
				+ "the text of friends, ignore, chat channel, clan, trade, duel, group ironman and party screens; elsewhere the player's own name reads You "
				+ "and other players' names their Adventurer stand-in or nothing. Never other players' chat, or private, clan or friends chat.");
		}
		osrs.addProperty("clip_marks", "osrs.clip_mark {look_back_s, tick} when the player presses the clip key: the look_back_s seconds before the row are a clip they asked for.");
		if (!config.fightNames().trim().isEmpty())
		{
			osrs.addProperty("fights", "osrs.fight {name, npc_id, phase: start|end} when one of the NPCs the player listed comes near and 30 seconds after it is gone"
				+ (config.fightsOnly() ? "; this recording holds only such a fight." : "."));
		}
		if (config.recordClicks())
		{
			osrs.addProperty("clicks", "Recorded because Record your clicks is on: osrs.click for each menu option the player chose, {option, action: the menu action type, "
				+ "actor: the recorded figure it was on, target: the menu's target text without tags, group: the interface group clicked in, item, object: the object id, "
				+ "at: [x, y] on the canvas, tile: [x, y, plane] the world tile an object, ground item or walk click was on (none on a boat's deck), "
				+ "panel: the open side tab, tick: the game tick, cycle: the client cycle}, at most " + MAX_EVENTS + " a part. "
				+ "Never typed text, and nothing while the bank PIN, name entry or report screens are open; a player is named only by their figure, "
				+ "and a target inside the chatbox, private chat or a social screen is left out.");
		}
		header.add("osrs", osrs);
		JsonObject meta = new JsonObject();
		meta.addProperty("id", session.id);
		meta.addProperty("title", "Old School RuneScape memory");
		meta.addProperty("series", series);
		meta.addProperty("part", part);
		meta.addProperty("duration", 0);
		meta.addProperty("description", "Local client observations begin after the writer accepts recording. "
			+ "Player and actor positions once per game tick, with each actor's facing: eligible actors in the loaded scene on the player's plane, "
			+ "nearest first, at most " + TRACKED_PER_TICK + " at a time and " + MAX_NPC_ACTORS + " NPCs and " + MAX_PLAYER_ACTORS + " players in all. "
			+ "Ground cells are discovered within " + radius + " tiles on the player's plane, at most " + MAX_CELLS + ". "
			+ "Objects and ground items cover the whole loaded scene on all planes, at most " + MAX_SCENE_OBJECTS + " objects a scene load. "
			+ "Objects appearing or vanishing are exact transitions with no known cause. "
			+ "Optional own public chat and NPC overhead speech share a " + MAX_SPEECH + "-line budget. "
			+ "Instanced areas include the loaded scene's corner heights on all planes. "
			+ "Optional drops and milestones: loot received as item ids, quantities and Grand Exchange values, and a closed list of the game's own milestone messages "
			+ "(kill counts, pets, collection log, clues, tasks and the like) reduced to their kind and numbers, never the message text. "
			+ (config.recordInterface()
				? "The player's own interface (inventory, worn items, prayers, spellbook, layout and chatbox) and every open interface, the bank included, are recorded; see osrs.interface. "
					+ "Unloaded space, earlier history, other players' names and chat, private/clan/friends chat, the bank PIN, typed input, other players' inventories and actors on other planes are absent."
				: "Unloaded space, earlier history, other players' chat, private/clan/friends chat, inventories and actors on other planes are absent."));
		header.add("session", meta);
		JsonArray actorList = new JsonArray();
		actorList.add(actorEntry(PLAYER, playerName, PLAYER_COLOR));
		header.add("actors", actorList);
		header.addProperty("channel_rule", "Local scene observations, optional own public chat and NPC overhead speech, optional drops and allowlisted milestone messages as structured fields only"
			+ (config.recordInterface() ? ", and the player's own interface (inventory, worn items, prayers, spellbook, layout, chatbox game and NPC lines and own public chat) "
				+ "and every open interface, the bank included, without other players' names, social screens' text or typed input" : "")
			+ "; other-player names and chat, private/clan/friends chat" + (config.recordInterface() ? ", the bank PIN and login screens" : "")
			+ " and account credentials are excluded; the account is named only by an opaque salted key.");
		header.addProperty("clock", "ts is capture UTC + elapsed_s; elapsed_s is monotonic wall time, not game ticks. Equal-time records retain file order.");
		return header;
	}

	private static JsonObject actorEntry(String id, String name, String color)
	{
		JsonObject actor = new JsonObject();
		actor.addProperty("id", id);
		actor.addProperty("name", name);
		actor.addProperty("color", color);
		return actor;
	}

	private void camera(WorldView view)
	{
		if (cameraCount >= MAX_CAMERA)
		{
			stop("camera limit", true);
			return;
		}
		// A GPU renderer (the GPU plugin, 117 HD) draws from the floating-point camera, whose angles are radians;
		// the CPU renderer from the whole-number one, 16384 units a turn. Both are written in 2048 units a turn.
		boolean gpu = client.isGpu() && Float.isFinite(client.getCameraFpX()) && Float.isFinite(client.getCameraFpYaw());
		double x = gpu ? client.getCameraFpX() : client.getCameraX();
		double y = gpu ? client.getCameraFpY() : client.getCameraY();
		double z = gpu ? client.getCameraFpZ() : client.getCameraZ();
		double yaw = gpu ? turnUnits(client.getCameraFpYaw()) : client.getCameraYaw() / 8.0;
		double pitch = gpu ? turnUnits(client.getCameraFpPitch()) : client.getCameraPitch() / 8.0;
		int scale = client.getScale();
		int width = client.getViewportWidth(), height = client.getViewportHeight();
		int baseX = view.getBaseX(), baseY = view.getBaseY();
		if (scale <= 0 || (x == 0 && y == 0 && z == 0))
		{
			return;
		}
		double[] now = {milli(x), milli(y), milli(z), milli(yaw), milli(pitch), scale, width, height, baseX, baseY};
		if (Arrays.equals(now, lastCamera))
		{
			return;
		}
		lastCamera = now;
		JsonArray sample = new JsonArray(8);
		// Client camera Y is north and Z height, downward-positive.
		sample.add(milli(baseX + x / SceneMapper.LOCAL_TILE_SIZE));
		sample.add(milli(baseY + y / SceneMapper.LOCAL_TILE_SIZE));
		if (gpu) { sample.add(milli(-z)); } else { sample.add((int) -z); }
		sample.add(milli(yaw));
		sample.add(milli(pitch));
		sample.add(scale);
		sample.add(width);
		sample.add(height);
		JsonObject payload = scenePayload();
		payload.add("camera", sample);
		if (emit("osrs.camera", session.time(), payload, PLAYER))
		{
			cameraCount++;
		}
	}

	private JsonObject scenePayload()
	{
		JsonObject payload = new JsonObject();
		payload.addProperty("dimension", session.dimension);
		return payload;
	}

	private boolean emit(String type, double t, JsonObject payload, String user)
	{
		return emit(type, t, payload, user, false);
	}

	private boolean emit(String type, double t, JsonObject payload, String user, boolean control)
	{
		if (armed || (!recording && !control)) { return false; }
		JsonObject row = session.record(type, t, payload, user);
		if (recorder.enqueue(row, control))
		{
			return true;
		}
		if (!control)
		{
			stop(recorder.full() ? "file size limit" : "recorder unavailable", recorder.full());
		}
		return false;
	}

	/** False when the tick stopped early, so a pending scene load is retried. */
	public boolean tick(boolean rediscover)
	{
		if (!recording)
		{
			return false;
		}
		if (recorder.state() == Recorder.State.FAILED)
		{
			stop("recorder unavailable", false);
			return false;
		}
		double t = session.time();
		if (!armed && checkLimit(t))
		{
			return false;
		}
		WorldView view = client.getTopLevelWorldView();
		seeBoats(view);
		Player me = client.getLocalPlayer();
		if (view == null || me == null || me.getWorldLocation() == null)
		{
			return false;
		}
		if (armed)
		{
			// Wait until the welcome screen closes; the loaded world is not yet animating.
			if (welcomeScreenUp())
			{
				statusLine = "Waiting for you to enter the world";
				return false;
			}
			open();
			t = session.time();
			rediscover = true;
		}
		WorldPoint at = onMap(me);
		int cellsBefore = known.size();
		int[] scene = null;
		if (rediscover) { seedActors(view); }
		vitals(t);
		audio(t);
		if (fightAtStart != null && opened())
		{
			fight(fightAtStart, fightAtStartNpc, true);
			fightAtStart = null;
		}
		if (config.recordInterface()) { playerInterface(t); }
		if (rediscover || !Arrays.equals(lastRegions, regions(view)))
		{
			region(view, t);
		}
		if (!recording) { return false; }
		Scene skyScene = view.getScene();
		JsonObject sky = sceneSkybox.changed(skyScene == null ? null : skyScene.getSkybox(),
			client.getTextureProvider() == null ? 0.8 : client.getTextureProvider().getBrightness());
		if (sky != null)
		{
			if (skyboxCount >= 2000) { stop("skybox limit", true); return false; }
			sky.addProperty("dimension", session.dimension);
			if (!emit("osrs.skybox", t, sky, PLAYER)) { return false; }
			skyboxCount++;
		}
		if (rediscover)
		{
			scene = baselineScene(view, t);
		}
		else { changedImpostors(t); }
		if (!recording) { return false; }
		long cell = SceneMapper.key(at.getX(), at.getPlane(), at.getY());
		if (rediscover || cell != lastPlayerCell)
		{
			lastPlayerCell = cell;
			discoverCells(view, at, t);
		}
		if (!recording)
		{
			return false;
		}
		if (boats) { boatScenes(view, t); }
		if (!recording) { return false; }
		appearance(me, PLAYER, t);
		pose(view, me, PLAYER, at, t, true, -1);
		JsonArray icons = headIcon(null, me, PLAYER);
		JsonArray crowd = new JsonArray();
		int npcsSeen = 0;
		int playersSeen = 0;
		crowdActors = inThePicture(view, me, at);
		for (Actor other : crowdActors)
		{
			String id = idOf(other);
			// announce reads the name only for a first presence.
			boolean seen = actors.contains(id);
			if (other instanceof NPC)
			{
				NPC npc = (NPC) other;
				String name = seen ? null : SceneMapper.objectMaterial(npc.getName()) == null ? "NPC" : npc.getName();
				if (announce(id, name, NPC_COLOR, "npc", npc.getId(), shownNpcId(npc), npc.getCombatLevel(), t))
				{
					npcVariant(npc, id, t);
					crowdPose(crowd, view, me, npc, id, onMap(npc), npc.getId());
					icons = headIcon(icons, npc, id);
					npcsSeen++;
				}
			}
			else
			{
				Player player = (Player) other;
				if (announce(id, seen ? null : pseudonym(player.getName()), OTHER_PLAYER_COLOR, "player", -1, -1, -1, t))
				{
					appearance(player, id, t);
					crowdPose(crowd, view, me, player, id, onMap(player), -1);
					icons = headIcon(icons, player, id);
					playersSeen++;
				}
			}
		}
		if (crowd.size() > 0)
		{
			if (poseCount + crowd.size() > MAX_POSES)
			{
				stop("pose limit", true);
				return false;
			}
			JsonObject payload = scenePayload();
			payload.add("poses", crowd);
			if (emit(RowTypes.POSES, t, payload, PLAYER))
			{
				poseCount += crowd.size();
			}
		}
		if (icons != null && recording && headIconCount < MAX_HITS)
		{
			JsonObject payload = scenePayload();
			payload.add("icons", icons);
			if (emit(RowTypes.HEAD_ICONS, t, payload, PLAYER)) { headIconCount += icons.size(); }
		}
		if (recording) { bossHp(me, t); }
		if (recording && scene != null)
		{
			emit("osrs.scene_loaded", t, sceneLoaded(client.getTickCount(), view.getBaseX(), view.getBaseY(), at,
				known.size() - cellsBefore, scene, npcsSeen, playersSeen), PLAYER);
		}
		int seconds = (int) t % 60;
		statusLine = "Recording " + (int) t / 60 + (seconds < 10 ? ":0" : ":") + seconds + " · " + known.size() + " cells · " + objectCount + " objects"
			+ (cellLimit || sceneTruncated ? " · area captured" : "");
		return true;
	}

	private boolean welcomeScreenUp()
	{
		Widget screen = client.getWidget(InterfaceID.WelcomeScreen.UNIVERSE);
		return screen != null && !screen.isHidden();
	}

	/** Only rolling captures need to fit a complete clip into a single file. */
	void coverClip(double remainingS)
	{
		if (clipMotion == null) { clipMotion = new ClipMotion(); }
		clipMotion.cover(seconds() + remainingS);
	}

	void coverHistory(int seconds, int samples)
	{
		if (clipMotion == null) { clipMotion = new ClipMotion(); }
		clipMotion.coverHistory(seconds, samples, crowdActors.size());
	}

	public void clientTick()
	{
		walkFrame();
		if (!opened())
		{
			return;
		}
		WorldView view = client.getTopLevelWorldView();
		seeBoats(view);
		Player me = client.getLocalPlayer();
		if (view == null || me == null || me.getWorldLocation() == null)
		{
			return;
		}
		if (config.recordInterface() && interfaceRows.tabChanged(client))
		{
			playerInterface(session.time());
			if (!recording) { return; }
		}
		WorldPoint at = onMap(me);
		Bounds bounds = new Bounds(view, at);
		JsonArray samples = new JsonArray();
		motionSample(samples, me, PLAYER, at, bounds);
		boolean npcs = !crowdActors.isEmpty() && config.trackNpcs(), players = !crowdActors.isEmpty() && config.trackPlayers();
		int localSamples = samples.size();
		int size = crowdActors.size();
		int allowance = clipMotion == null || size == 0 ? size : clipMotion.allowance(session.time(), motionCount, boats);
		// Resume where we left off. In a packed scene this spreads updates across client ticks
		// and avoids spending the whole budget on the nearest few actors.
		for (int i = 0; i < size && samples.size() - localSamples < allowance; i++)
		{
			if (nextCrowdActor >= size) { nextCrowdActor = 0; }
			Actor other = crowdActors.get(nextCrowdActor++);
			String id = idOf(other);
			if (!presentActors.contains(other) || !actors.contains(id)) { continue; }
			WorldPoint here = onMap(other);
			if (other == me || (tracked(other, npcs, players) && bounds.holds(here)))
			{
				motionSample(samples, other, id, here, bounds);
			}
		}
		if (clipMotion != null) { clipMotion.sampled(samples.size() - localSamples); }
		sceneEffects(view, at.getPlane());
		if (!recording) { return; }
		camera(view);
		JsonArray boatSamples = boats && recording ? boatPoses(view) : null;
		int count = samples.size() + (boatSamples == null ? 0 : boatSamples.size());
		if (!recording || count == 0)
		{
			return;
		}
		if (motionCount + count > MAX_MOTION)
		{
			stop("motion limit", true);
			return;
		}
		JsonObject payload = scenePayload();
		payload.add("samples", samples);
		if (boatSamples != null && boatSamples.size() > 0) { payload.add("boats", boatSamples); }
		if (emit(RowTypes.MOTION, session.time(), payload, PLAYER))
		{
			motionCount += count;
		}
	}

	private void sceneEffects(WorldView view, int plane)
	{
		double t = session.time();
		int color = client.getSkyboxColor() & 0xffffff;
		if (skyColor == null || skyColor != color)
		{
			if (environmentCount >= MAX_CAMERA) { stop("environment limit", true); return; }
			JsonObject payload = scenePayload();
			payload.addProperty("sky_color", color);
			if (!emit("osrs.environment", t, payload, PLAYER)) { return; }
			skyColor = color;
			environmentCount++;
		}
		Deque<GraphicsObject> graphics = view.getGraphicsObjects();
		int cycle = client.getGameCycle();
		if (sameGraphics(graphics, plane, cycle)) { return; }
		Map<GraphicsObject, Integer> visible = new IdentityHashMap<>();
		JsonArray started = new JsonArray(), ended = new JsonArray();
		int scanned = 0;
		if (graphics != null) for (GraphicsObject graphic : graphics)
		{
			if (++scanned > 4096) { stop("scene effect limit", true); return; }
			LocalPoint local = graphic.getLocation();
			if (graphic.finished() || graphic.getLevel() != plane || local == null
				|| graphic.getStartCycle() > cycle) { continue; }
			Integer key = sceneGraphics.get(graphic);
			if (key == null)
			{
				if (graphicCount >= MAX_EVENTS) { stop("scene effect limit", true); return; }
				key = ++graphicCount;
				JsonArray sample = new JsonArray();
				sample.add(key);
				sample.add(graphic.getId());
				sample.add(view.getBaseX() + local.getX() / 128.0);
				sample.add(view.getBaseY() + local.getY() / 128.0);
				sample.add(plane);
				sample.add(-graphic.getZ());
				sample.add(Math.max(0, graphic.getAnimationFrame()));
				started.add(sample);
			}
			visible.put(graphic, key);
		}
		for (Map.Entry<GraphicsObject, Integer> entry : sceneGraphics.entrySet())
		{
			if (!visible.containsKey(entry.getKey())) { ended.add(entry.getValue()); }
		}
		if (started.size() == 0 && ended.size() == 0) { return; }
		JsonObject payload = scenePayload();
		payload.add("spawn", started);
		payload.add("end", ended);
		if (emit("osrs.graphics", t, payload, PLAYER))
		{
			sceneGraphics.clear();
			sceneGraphics.putAll(visible);
		}
	}

	/** True when the spot animations drawn are exactly the ones already written, so none starts or ends. */
	private boolean sameGraphics(Deque<GraphicsObject> graphics, int plane, int cycle)
	{
		drawnGraphics.clear();
		int scanned = 0;
		if (graphics != null) for (GraphicsObject graphic : graphics)
		{
			if (++scanned > 4096) { return false; }
			if (graphic.finished() || graphic.getLevel() != plane || graphic.getLocation() == null
				|| graphic.getStartCycle() > cycle) { continue; }
			if (!sceneGraphics.containsKey(graphic)) { return false; }
			drawnGraphics.put(graphic, Boolean.TRUE);
		}
		return drawnGraphics.size() == sceneGraphics.size();
	}

	/** The actor's visible state when it changed; world is its tile, read this cycle. */
	private void motionSample(JsonArray samples, Actor actor, String id, WorldPoint world, Bounds bounds)
	{
		LocalPoint local = localOnMap(actor);
		if (local == null || world == null)
		{
			return;
		}
		int baseX = bounds.baseX, baseY = bounds.baseY;
		int x = local.getX(), y = local.getY(), plane = world.getPlane();
		int orientation = facing(actor), animation = actor.getAnimation();
		int frame = actor.getAnimationFrame(), poseAnimation = actor.getPoseAnimation();
		long[] previous = lastMotion.get(id);
		// The viewer advances animation frames from elapsed time.
		// Record frame rewinds to preserve animation restarts.
		if (previous != null && previous[0] == x && previous[1] == y && previous[2] == plane
			&& previous[3] == orientation && previous[4] == animation && previous[6] == poseAnimation && frame >= previous[5]
			&& previous[7] == baseX && previous[8] == baseY)
		{
			previous[5] = frame;
			return;
		}
		long[] now = previous != null ? previous : new long[9];
		now[0] = x; now[1] = y; now[2] = plane; now[3] = orientation; now[4] = animation;
		now[5] = frame; now[6] = poseAnimation; now[7] = baseX; now[8] = baseY;
		if (previous == null) { lastMotion.put(id, now); }
		JsonArray sample = new JsonArray(8);
		sample.add(id);
		sample.add(tiles(baseX, x));
		sample.add(tiles(baseY, y));
		sample.add(plane);
		sample.add(orientation);
		sample.add(animation);
		sample.add(frame);
		sample.add(poseAnimation);
		samples.add(sample);
	}

	/** A scene base plus a local coordinate, in tiles to three decimals. */
	private static double tiles(int base, int local)
	{
		return milli(base + local / (double) SceneMapper.LOCAL_TILE_SIZE);
	}

	/** Radians as 2048 units a turn, from 0 up to 2048. */
	static double turnUnits(double radians)
	{
		double units = radians * 2048.0 / (2 * Math.PI) % 2048.0;
		return units < 0 ? units + 2048.0 : units;
	}

	private static double milli(double value)
	{
		return Math.round(value * 1000.0) / 1000.0;
	}

	private static int[] regions(WorldView view)
	{
		int[] regions = view.getMapRegions();
		return regions == null ? new int[0] : regions;
	}

	private void region(WorldView view, double t)
	{
		int[] regions = regions(view);
		if (!view.isInstance())
		{
			for (int id : regions) { visitedRegions.add(id); }
			if (visitedRegions.size() > MAX_SURFACE_REGIONS)
			{
				stop("map area limit", true);
				return;
			}
		}
		lastRegions = regions.clone();
		JsonObject payload = new JsonObject();
		payload.add("regions", ints(regions));
		payload.addProperty("base_x", view.getBaseX());
		payload.addProperty("base_y", view.getBaseY());
		payload.addProperty("plane", view.getPlane());
		payload.addProperty("instance", view.isInstance());
		if (view.isInstance() && view.getInstanceTemplateChunks() != null)
		{
			JsonArray planes = new JsonArray();
			for (int[][] plane : view.getInstanceTemplateChunks())
			{
				JsonArray columns = new JsonArray();
				if (plane != null) { for (int[] column : plane) { columns.add(ints(column)); } }
				planes.add(columns);
			}
			payload.add("instance_template_chunks", planes);
		}
		payload.addProperty("dimension", session.dimension);
		emit(RowTypes.REGION, t, payload, PLAYER);
		if (view.isInstance() && !instanceHeightsWritten)
		{
			int[][][] heights = view.getTileHeights();
			if (heights != null && heights.length > 0)
			{
				// A separate bounded row per plane stays below the importer's 256 KiB
				// record limit. Heights come from the assembled scene, including seams
				// and the outer corner border; cache plane heights cannot substitute.
				for (int p = 0; p < Math.min(4, heights.length); p++)
				{
					if (heights[p] == null || heights[p].length > 105) { continue; }
					JsonArray columns = new JsonArray();
					for (int[] column : heights[p])
					{
						columns.add(ints(column == null ? null : Arrays.copyOf(column, Math.min(105, column.length))));
					}
					JsonObject grid = new JsonObject();
					grid.addProperty("base_x", view.getBaseX());
					grid.addProperty("base_y", view.getBaseY());
					grid.addProperty("plane", p);
					grid.add("heights", columns);
					if (!emit(RowTypes.INSTANCE_HEIGHTS, t, grid, PLAYER)) { return; }
				}
				instanceHeightsWritten = true;
			}
		}
	}

	private List<Actor> inThePicture(WorldView view, Player me, WorldPoint at)
	{
		boolean npcs = config.trackNpcs(), players = config.trackPlayers();
		Bounds bounds = new Bounds(view, at);
		List<Actor> candidates = new ArrayList<>();
		// Distance in the high half, arrival in the low: the sort is stable, nearest first.
		long[] order = new long[presentActors.size()];
		for (Actor actor : presentActors)
		{
			if (actor == me || !tracked(actor, npcs, players)) { continue; }
			WorldPoint here = onMap(actor);
			if (!bounds.holds(here)) { continue; }
			order[candidates.size()] = (long) at.distanceTo(here) << 32 | candidates.size();
			candidates.add(actor);
		}
		Arrays.sort(order, 0, candidates.size());
		List<Actor> found = new ArrayList<>(candidates.size());
		for (int i = 0; i < candidates.size(); i++) { found.add(candidates.get((int) order[i])); }
		return found.size() > TRACKED_PER_TICK ? found.subList(0, TRACKED_PER_TICK) : found;
	}

	/** The main world's view as this tick read it; set where a tick reads it. */
	private WorldView mainView;
	/** Whether any boat is loaded this tick: on land no actor pays for the boat lookup. */
	private boolean boats;

	private void seeBoats(WorldView view)
	{
		mainView = view;
		IndexedObjectSet<? extends WorldEntity> entities = view == null ? null : view.worldEntities();
		boats = entities != null && entities.iterator().hasNext();
	}

	/**
	 * The Sailing boat an actor stands on, or null on land. On a boat the client
	 * reports the actor in the boat's own world view, whose tiles sit far off the
	 * map (x near 15000); the boat's world entity places that view on the map.
	 */
	private WorldEntity boatOf(Actor actor)
	{
		if (!boats || actor == null) { return null; }
		WorldView own = actor.getWorldView();
		if (own == null || own == mainView || own.isTopLevel()) { return null; }
		WorldView top = client.getTopLevelWorldView();
		if (top == null) { return null; }
		mainView = top;
		for (WorldEntity entity : top.worldEntities())
		{
			if (entity != null && entity.getWorldView() == own) { return entity; }
		}
		return null;
	}

	/** The actor's local point in the main world's scene, carried off its boat when it is on one. */
	private LocalPoint localOnMap(Actor actor)
	{
		LocalPoint local = actor.getLocalLocation();
		WorldEntity boat = local == null ? null : boatOf(actor);
		if (boat == null) { return local; }
		LocalPoint main = boat.transformToMainWorld(local);
		return main != null ? main : local;
	}

	/** The map tile the actor stands on: its own tile on land, the tile under it on a boat. */
	private WorldPoint onMap(Actor actor)
	{
		WorldPoint at = actor.getWorldLocation();
		WorldEntity boat = at == null ? null : boatOf(actor);
		if (boat == null || mainView == null) { return at; }
		LocalPoint local = actor.getLocalLocation();
		LocalPoint main = local == null ? null : boat.transformToMainWorld(local);
		return main == null ? at : WorldPoint.fromLocal(mainView, main.getX(), main.getY(), mainView.getPlane());
	}

	/** The actor's facing on the map: on a boat its facing on deck turned by the boat's heading. */
	private int facing(Actor actor)
	{
		WorldEntity boat = boatOf(actor);
		int orientation = actor.getCurrentOrientation();
		return boat == null ? orientation : (orientation + boat.getOrientation()) & 2047;
	}

	/**
	 * Each loaded boat's own scene, written when it is first seen and again when something on deck changed:
	 * its objects in the boat's own tiles (the land's object entries, x and y counted from the boat scene's
	 * corner) and, the first time, its ground as osrs.ground lays it out. "gone" when it unloads.
	 * Where the boat stands is in each osrs.motion row (`boatPoses`).
	 */
	private void boatScenes(WorldView top, double t)
	{
		Set<Integer> loaded = new HashSet<>();
		for (WorldEntity entity : top.worldEntities())
		{
			WorldView own = entity == null ? null : entity.getWorldView();
			if (own == null) { continue; }
			int id = own.getId();
			loaded.add(id);
			boolean known = boatScenes.containsKey(id);
			if (known && animationsChanged(id)) { boatsChanged.add(id); }
			if ((known && !boatsChanged.remove(id)) || (!known && boatScenes.size() >= MAX_BOATS)) { continue; }
			// A boat that loads after the scene did brings its crew with it.
			if (!known) { seedBoatActors(own); }
			if (!boatScene(entity, own, id, !known, t)) { return; }
		}
		for (Integer id : new ArrayList<>(boatScenes.keySet()))
		{
			if (loaded.contains(id)) { continue; }
			boatScenes.remove(id);
			boatPoses.remove(id);
			boatsChanged.remove(id);
			boatAnimated.remove(id);
			if (!emitBoat(boatRow(id, "gone"), t)) { return; }
		}
	}

	private boolean boatScene(WorldEntity entity, WorldView own, int id, boolean first, double t)
	{
		Scene scene = own.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		if (tiles == null) { return true; }
		int sizeX = Math.min(own.getSizeX(), Constants.SCENE_SIZE), sizeY = Math.min(own.getSizeY(), Constants.SCENE_SIZE);
		JsonArray objects = new JsonArray();
		List<Found> here = new ArrayList<>();
		List<Object[]> animated = new ArrayList<>();
		for (int plane = 0; plane < tiles.length; plane++)
		{
			for (int sx = 0; sx < Math.min(sizeX, tiles[plane].length); sx++)
			{
				for (int sy = 0; sy < Math.min(sizeY, tiles[plane][sx].length); sy++)
				{
					Tile tile = tiles[plane][sx][sy];
					if (tile == null) { continue; }
					here.clear();
					anchoredObjects(tile, sx, sy, here);
					for (Found found : here)
					{
						if (objects.size() >= MAX_BOAT_OBJECTS) { continue; }
						JsonObject entry = entry(found.signature, sx, sy, plane);
						DynamicObject moving = dynamic(found.object);
						if (moving != null && animated.size() < MAX_BOAT_OBJECTS)
						{
							int animation = animationOf(moving);
							animated.add(new Object[]{moving, animation});
							if (animation >= 0) { entry.addProperty("animation", animation); }
						}
						objects.add(entry);
					}
				}
			}
		}
		boatAnimated.put(id, animated);
		String written = objects.toString();
		if (!first && written.equals(boatScenes.get(id))) { return true; }
		boatScenes.put(id, written);
		JsonObject payload = boatRow(id, "scene");
		WorldEntityConfig kind = entity.getConfig();
		if (kind != null) { payload.addProperty("config_id", kind.getId()); }
		payload.addProperty("size_x", sizeX);
		payload.addProperty("size_y", sizeY);
		payload.add("objects", objects);
		if (!emitBoat(payload, t)) { return false; }
		if (!first) { return true; }
		for (JsonObject ground : GroundRows.of(own, session.dimension, sizeX, sizeY))
		{
			ground.addProperty("boat", "boat:" + id);
			ground.addProperty("scope", "ground");
			if (!emitBoat(ground, t)) { return false; }
		}
		return true;
	}

	/** The object's renderable when the client animates it (a cannon, a brazier): what it is playing can change. */
	private static DynamicObject dynamic(TileObject object)
	{
		Renderable renderable = object instanceof GameObject ? ((GameObject) object).getRenderable() : null;
		return renderable instanceof DynamicObject ? (DynamicObject) renderable : null;
	}

	private static int animationOf(DynamicObject object)
	{
		net.runelite.api.Animation animation = object.getAnimation();
		return animation == null ? -1 : animation.getId();
	}

	/** Whether any animated object on this boat now plays something other than what was written. */
	private boolean animationsChanged(int id)
	{
		List<Object[]> animated = boatAnimated.get(id);
		if (animated == null) { return false; }
		for (Object[] held : animated)
		{
			if (animationOf((DynamicObject) held[0]) != (Integer) held[1]) { return true; }
		}
		return false;
	}

	private JsonObject boatRow(int id, String scope)
	{
		JsonObject payload = scenePayload();
		payload.addProperty("boat", "boat:" + id);
		payload.addProperty("scope", scope);
		return payload;
	}

	private boolean emitBoat(JsonObject payload, double t)
	{
		if (boatRows >= MAX_BOAT_ROWS) { return true; }
		boatRows++;
		return emit(RowTypes.BOAT, t, payload, PLAYER);
	}

	/**
	 * Where each written boat stands this client cycle, when it moved: [boat, x, y, plane, dx, dy], x and y the
	 * map tile under the centre of the boat's own scene and dx, dy the map direction of the boat's own +x. Both
	 * are read through transformToMainWorld, so a reader places any tile of the boat without knowing the
	 * client's pivot or which way its heading counts.
	 */
	private JsonArray boatPoses(WorldView top)
	{
		JsonArray poses = new JsonArray();
		for (WorldEntity entity : top.worldEntities())
		{
			WorldView own = entity == null ? null : entity.getWorldView();
			if (own == null || !boatScenes.containsKey(own.getId())) { continue; }
			int sizeX = Math.min(own.getSizeX(), Constants.SCENE_SIZE), sizeY = Math.min(own.getSizeY(), Constants.SCENE_SIZE);
			LocalPoint centre = new LocalPoint(sizeX * SceneMapper.LOCAL_TILE_SIZE / 2, sizeY * SceneMapper.LOCAL_TILE_SIZE / 2, own);
			LocalPoint main = entity.transformToMainWorld(centre);
			LocalPoint ahead = main == null ? null : entity.transformToMainWorld(centre.dx(SceneMapper.LOCAL_TILE_SIZE));
			if (ahead == null) { continue; }
			long x = Math.round((top.getBaseX() + main.getX() / (double) SceneMapper.LOCAL_TILE_SIZE) * 1000.0);
			long y = Math.round((top.getBaseY() + main.getY() / (double) SceneMapper.LOCAL_TILE_SIZE) * 1000.0);
			long dx = Math.round((ahead.getX() - main.getX()) * 1000.0 / SceneMapper.LOCAL_TILE_SIZE);
			long dy = Math.round((ahead.getY() - main.getY()) * 1000.0 / SceneMapper.LOCAL_TILE_SIZE);
			long[] now = {x, y, dx, dy, top.getPlane()};
			if (Arrays.equals(now, boatPoses.put(own.getId(), now))) { continue; }
			JsonArray pose = new JsonArray(6);
			pose.add("boat:" + own.getId());
			pose.add(x / 1000.0);
			pose.add(y / 1000.0);
			pose.add(top.getPlane());
			pose.add(dx / 1000.0);
			pose.add(dy / 1000.0);
			poses.add(pose);
		}
		return poses;
	}

	private String idOf(Actor actor)
	{
		String cached = actorIds.get(actor);
		if (cached != null) { return cached; }
		String id = actor instanceof NPC ? npcActorId((NPC) actor)
			: "player:" + pseudonym(actor.getName()).toLowerCase(Locale.ROOT).replace(' ', '-');
		actorIds.put(actor, id);
		return id;
	}

	private static String npcActorId(NPC npc)
	{
		String name = SceneMapper.objectMaterial(npc.getName());
		return "npc:" + (name == null ? "unnamed" : name) + "#" + npc.getIndex();
	}

	private String pseudonym(String name)
	{
		String key = name == null ? "" : Text.removeTags(name).toLowerCase(Locale.ROOT);
		return pseudonyms.computeIfAbsent(key, k -> "Adventurer " + (pseudonyms.size() + 1));
	}

	private boolean announce(String id, String name, String color, String kind, int npcId, int shownNpcId, int combatLevel, double t)
	{
		if (leftIds.remove(id) && !lifecycle(id, "joined", t))
		{
			return false;
		}
		if (actors.contains(id))
		{
			return true;
		}
		boolean isNpc = "npc".equals(kind);
		if (isNpc ? npcActors >= MAX_NPC_ACTORS : playerActors >= MAX_PLAYER_ACTORS)
		{
			stop("actor limit", true);
			return false;
		}
		JsonObject payload = new JsonObject();
		JsonArray names = new JsonArray();
		names.add(name);
		payload.add("present_players", names);
		payload.addProperty("kind", kind);
		payload.addProperty("color", color);
		if (npcId >= 0)
		{
			payload.addProperty("npc_id", npcId);
			if (shownNpcId != npcId)
			{
				payload.addProperty("shown_npc_id", shownNpcId);
			}
		}
		if (combatLevel >= 0)
		{
			payload.addProperty("combat_level", combatLevel);
		}
		if (!emit(RowTypes.PRESENCE, t, payload, id))
		{
			return false;
		}
		actors.add(id);
		if (isNpc)
		{
			npcActors++;
		}
		else
		{
			playerActors++;
		}
		return true;
	}

	private void appearance(Player player, String id, double t)
	{
		PlayerComposition composition = player.getPlayerComposition();
		if (composition == null)
		{
			return;
		}
		int[] equipment = composition.getEquipmentIds();
		int[] colors = composition.getColors();
		int hash = 31 * Arrays.hashCode(equipment) + Arrays.hashCode(colors) + (composition.isFemale() ? 7 : 0)
			+ 13 * composition.getTransformedNpcId();
		Integer previous = appearance.get(id);
		if (previous != null && previous == hash)
		{
			return;
		}
		JsonObject payload = new JsonObject();
		payload.add("equipment_ids", ints(equipment));
		payload.add("colors", ints(colors));
		payload.addProperty("female", composition.isFemale());
		payload.addProperty("transformed_npc_id", composition.getTransformedNpcId());
		if (PLAYER.equals(id))
		{
			payload.addProperty("combat_level", player.getCombatLevel());
		}
		if (emit(RowTypes.APPEARANCE, t, payload, id))
		{
			appearance.put(id, hash);
		}
	}

	private static JsonArray ints(int[] values)
	{
		JsonArray list = new JsonArray();
		if (values != null)
		{
			for (int value : values)
			{
				list.add(value);
			}
		}
		return list;
	}

	private void pose(WorldView view, Actor actor, String id, WorldPoint at, double t, boolean look, int npcId)
	{
		if (poseCount >= MAX_POSES)
		{
			stop("pose limit", true);
			return;
		}
		int height = tileHeight(view, at);
		int[] ground = SceneMapper.groundCell(at.getX(), at.getY(), at.getPlane(), height);
		JsonObject payload = new JsonObject();
		JsonObject coords = new JsonObject();
		coords.addProperty("x", ground[0]);
		coords.addProperty("y", ground[1] + 1);
		coords.addProperty("z", ground[2]);
		payload.add("coords", coords);
		payload.addProperty("dimension", session.dimension);
		payload.addProperty("plane", at.getPlane());
		payload.addProperty("yaw", SceneMapper.yawDegrees(facing(actor)));
		if (look)
		{
			payload.addProperty("pitch", 0);
		}
		JsonObject osrs = new JsonObject();
		osrs.addProperty("world_x", at.getX());
		osrs.addProperty("world_y", at.getY());
		if (npcId >= 0)
		{
			osrs.addProperty("npc_id", npcId);
		}
		osrs.addProperty("orientation", facing(actor));
		osrs.addProperty("animation", actor.getAnimation());
		osrs.addProperty("pose_animation", actor.getPoseAnimation());
		osrs.addProperty("animation_frame", actor.getAnimationFrame());
		osrs.addProperty("graphic", actor.getGraphic());
		osrs.addProperty("graphic_height", actor.getGraphicHeight());
		osrs.addProperty("logical_height", actor.getLogicalHeight());
		osrs.addProperty("health_ratio", actor.getHealthRatio());
		osrs.addProperty("health_scale", actor.getHealthScale());
		String interacting = interactingId(actor, client.getLocalPlayer());
		if (interacting != null)
		{
			osrs.addProperty("interacting", interacting);
		}
		payload.add("osrs", osrs);
		if (emit(RowTypes.POSITION, t, payload, id))
		{
			poseCount++;
		}
	}

	/** HP, prayer, run energy (0.01%) and special attack (0.1%), on change. */
	private void vitals(double t)
	{
		int[] now = {
			client.getBoostedSkillLevel(Skill.HITPOINTS),
			client.getRealSkillLevel(Skill.HITPOINTS),
			client.getBoostedSkillLevel(Skill.PRAYER),
			client.getRealSkillLevel(Skill.PRAYER),
			client.getEnergy(),
			client.getVarpValue(VarPlayerID.SA_ENERGY),
		};
		if (lastVitals != null && Arrays.equals(lastVitals, now))
		{
			return;
		}
		lastVitals = now;
		JsonObject payload = new JsonObject();
		payload.addProperty("hp", now[0]);
		payload.addProperty("hp_max", now[1]);
		payload.addProperty("prayer", now[2]);
		payload.addProperty("prayer_max", now[3]);
		payload.addProperty("energy", now[4]);
		payload.addProperty("special", now[5]);
		payload.addProperty("dimension", session.dimension);
		emit("osrs.vitals", t, payload, PLAYER);
	}

	/** The game's volumes, 0 to 100, on change; the client neither plays nor reports a sound its volumes round to silence. */
	private void audio(double t)
	{
		if (!config.recordGameSounds()) { lastAudio = null; return; }
		Preferences preferences = client.getPreferences();
		if (preferences == null) { return; }
		int[] now = {
			// The slider and mute button set this varp; OPTION_MASTER_VOLUME_DESKTOP is a saved copy the client never reads.
			client.getVarpValue(VarPlayerID.OPTION_MASTER_VOLUME),
			preferences.getSoundEffectVolume(),
			preferences.getAreaSoundEffectVolume(),
		};
		if (lastAudio != null && Arrays.equals(lastAudio, now))
		{
			return;
		}
		lastAudio = now;
		JsonObject payload = new JsonObject();
		payload.addProperty("master", now[0]);
		payload.addProperty("sounds", now[1]);
		payload.addProperty("area_sounds", now[2]);
		payload.addProperty("dimension", session.dimension);
		emit("osrs.audio", t, payload, PLAYER);
	}

	/**
	 * Adds [id, prayer, skull, archive and sprite pairs] to changed, made on first use, when they differ from the last written:
	 * the icons over each head as the client showed them at that moment, so a replay in Embertide Studio looks like the game did.
	 * Nothing is worked out from them and nothing is shown in game: the in-game viewer skips these rows (RowTypes.NOT_SHOWN_IN_GAME).
	 */
	private JsonArray headIcon(JsonArray changed, Actor actor, String id)
	{
		int prayer = -1, skull = -1, pairs = 0;
		int[] archives = null;
		short[] sprites = null;
		if (actor instanceof Player)
		{
			prayer = prayerFrame(((Player) actor).getOverheadIcon());
			skull = Math.max(-1, ((Player) actor).getSkullIcon());
		}
		else if (actor instanceof NPC)
		{
			archives = ((NPC) actor).getOverheadArchiveIds();
			sprites = archives == null ? null : ((NPC) actor).getOverheadSpriteIds();
			for (int i = 0; sprites != null && i < Math.min(archives.length, sprites.length); i++)
			{
				if (archives[i] >= 0 && sprites[i] >= 0) { pairs++; }
			}
		}
		int[] last = headIcons.get(id);
		if (last == null ? prayer < 0 && skull < 0 && pairs == 0 : sameIcons(last, prayer, skull, archives, sprites, pairs))
		{
			return changed;
		}
		int[] now = new int[2 + 2 * pairs];
		now[0] = prayer;
		now[1] = skull;
		for (int i = 0, at = 2; at < now.length; i++)
		{
			if (archives[i] >= 0 && sprites[i] >= 0)
			{
				now[at++] = archives[i];
				now[at++] = sprites[i];
			}
		}
		headIcons.put(id, now);
		JsonArray entry = new JsonArray(now.length + 1);
		entry.add(id);
		for (int value : now) { entry.add(value); }
		if (changed == null) { changed = new JsonArray(); }
		changed.add(entry);
		return changed;
	}

	private static boolean sameIcons(int[] last, int prayer, int skull, int[] archives, short[] sprites, int pairs)
	{
		if (last[0] != prayer || last[1] != skull || last.length != 2 + 2 * pairs) { return false; }
		for (int i = 0, at = 2; at < last.length; i++)
		{
			if (archives[i] < 0 || sprites[i] < 0) { continue; }
			if (last[at++] != archives[i] || last[at++] != sprites[i]) { return false; }
		}
		return true;
	}

	/** The frame of sprite 440 the client draws for icon, -1 for none; by name, so a reordered enum cannot shift it. */
	static int prayerFrame(HeadIcon icon)
	{
		if (icon == null) { return -1; }
		switch (icon)
		{
			case MELEE: return 0;
			case RANGED: return 1;
			case MAGIC: return 2;
			case RETRIBUTION: return 3;
			case SMITE: return 4;
			case REDEMPTION: return 5;
			case RANGE_MAGE: return 6;
			case RANGE_MELEE: return 7;
			case MAGE_MELEE: return 8;
			case RANGE_MAGE_MELEE: return 9;
			case WRATH: return 10;
			case SOUL_SPLIT: return 11;
			case DEFLECT_MELEE: return 12;
			case DEFLECT_RANGE: return 13;
			case DEFLECT_MAGE: return 14;
			default: return -1;
		}
	}

	/** The client's HP bar at the top of the screen, on change from the first tick it is shown or its max is above 0. */
	private void bossHp(Player me, double t)
	{
		Widget bar = client.getWidget(InterfaceID.HpbarHud.HP);
		int[] now = {
			bar != null && !bar.isHidden() ? 1 : 0,
			client.getVarpValue(VarPlayerID.HPBAR_HUD_NPC),
			client.getVarbitValue(VarbitID.HPBAR_HUD_HP),
			client.getVarbitValue(VarbitID.HPBAR_HUD_BASEHP),
			client.getVarbitValue(VarbitID.HPBAR_HUD_BOSS),
			client.getVarbitValue(VarbitID.HPBAR_HUD_LOWER_THRESHOLD),
			client.getVarbitValue(VarbitID.HPBAR_HUD_UPPER_THRESHOLD),
			client.getVarbitValue(VarbitID.HPBAR_HUD_HP_1),
			client.getVarbitValue(VarbitID.HPBAR_HUD_HP_2),
		};
		if (lastBossHp == null && now[0] == 0 && now[3] <= 0) { return; }
		String actor = now[0] == 1 && now[1] >= 0 ? bossActor(me, now[1]) : null;
		if (lastBossHp != null && Arrays.equals(lastBossHp, now) && Objects.equals(actor, lastBossActor)) { return; }
		if (bossHpCount >= MAX_EVENTS) { return; }
		lastBossHp = now;
		lastBossActor = actor;
		JsonObject payload = new JsonObject();
		payload.addProperty("shown", now[0] == 1);
		payload.addProperty("npc_id", now[1]);
		payload.addProperty("hp", now[2]);
		payload.addProperty("max", now[3]);
		payload.addProperty("boss", now[4] == 1);
		JsonArray markers = new JsonArray(4);
		for (int i = 5; i < 9; i++) { markers.add(now[i]); }
		payload.add("markers", markers);
		if (actor != null) { payload.addProperty("actor", actor); }
		payload.addProperty("dimension", session.dimension);
		if (emit("osrs.boss_hp", t, payload, actor == null ? PLAYER : actor)) { bossHpCount++; }
	}

	/** The recorded actor a bar is for: the player's target when it is that NPC, else the only such NPC in the picture. */
	private String bossActor(Player me, int npcId)
	{
		Actor target = me.getInteracting();
		String id = target instanceof NPC && isNpc((NPC) target, npcId) ? actorIds.get(target) : null;
		if (id != null) { return actors.contains(id) ? id : null; }
		for (Actor actor : crowdActors)
		{
			if (!(actor instanceof NPC) || !isNpc((NPC) actor, npcId)) { continue; }
			if (id != null) { return null; }
			id = actorIds.get(actor);
		}
		return id != null && actors.contains(id) ? id : null;
	}

	private static boolean isNpc(NPC npc, int npcId)
	{
		return npc.getId() == npcId || shownNpcId(npc) == npcId;
	}

	// -1 while hidden
	private static int shownNpcId(NPC npc)
	{
		NPCComposition shown = npc.getTransformedComposition();
		return shown == null ? -1 : shown.getId();
	}

	private void npcVariant(NPC npc, String id, double t)
	{
		int shown = shownNpcId(npc);
		Integer before = shownNpc.put(id, shown);
		if (before == null || before == shown)
		{
			return;
		}
		JsonObject payload = new JsonObject();
		payload.addProperty("npc_id", npc.getId());
		payload.addProperty("shown_npc_id", shown);
		emit("osrs.npc_variant", t, payload, id);
	}

	/** osrs.poses entry: [id, x, y, plane, height, orientation, animation, pose animation, frame, graphic,
	 * npc id, graphic height, client slot, logical height, health ratio, health scale, interacting]. Append only. */
	private void crowdPose(JsonArray crowd, WorldView view, Player me, Actor actor, String id, WorldPoint at, int npcId)
	{
		int height = tileHeight(view, at);
		int[] ground = SceneMapper.groundCell(at.getX(), at.getY(), at.getPlane(), height);
		JsonArray entry = new JsonArray(17);
		entry.add(id);
		entry.add(at.getX());
		entry.add(at.getY());
		entry.add(at.getPlane());
		entry.add(ground[1] + 1);
		entry.add(facing(actor));
		entry.add(actor.getAnimation());
		entry.add(actor.getPoseAnimation());
		entry.add(actor.getAnimationFrame());
		entry.add(actor.getGraphic());
		entry.add(npcId);
		entry.add(actor.getGraphicHeight());
		// The client slot preserves draw ordering for actors sharing a tile.
		entry.add(actor instanceof Player ? ((Player) actor).getId() : actor instanceof NPC ? ((NPC) actor).getIndex() : -1);
		entry.add(actor.getLogicalHeight());
		entry.add(actor.getHealthRatio());
		entry.add(actor.getHealthScale());
		entry.add(interactingId(actor, me));
		crowd.add(entry);
	}

	private static int tileHeight(WorldView view, WorldPoint at)
	{
		return cell(view.getTileHeights(), at.getPlane(), at.getX() - view.getBaseX(), at.getY() - view.getBaseY());
	}

	/** values[plane][sx][sy], 0 outside the grid. */
	private static int cell(int[][][] values, int plane, int sx, int sy)
	{
		return values == null || plane < 0 || plane >= values.length || sx < 0 || sy < 0
			|| sx >= values[plane].length || sy >= values[plane][sx].length ? 0 : values[plane][sx][sy];
	}

	private static short cell(short[][][] values, int plane, int sx, int sy)
	{
		return values == null || plane < 0 || plane >= values.length || sx < 0 || sy < 0
			|| sx >= values[plane].length || sy >= values[plane][sx].length ? 0 : values[plane][sx][sy];
	}

	/** Ground cells within the radius on the player's plane, nearest first. */
	private void discoverCells(WorldView view, WorldPoint at, double t)
	{
		Scene scene = view.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		if (cellLimit || tiles == null)
		{
			return;
		}
		short[][][] overlays = scene.getOverlayIds();
		short[][][] underlays = scene.getUnderlayIds();
		int[][][] heights = view.getTileHeights();
		int plane = at.getPlane();
		int atX = at.getX(), atY = at.getY(), baseX = view.getBaseX(), baseY = view.getBaseY();
		List<int[]> cells = new ArrayList<>();
		List<String> materials = new ArrayList<>();
		for (int[] step : ring())
		{
			int worldX = atX + step[0], worldY = atY + step[1];
			int sx = worldX - baseX, sy = worldY - baseY;
			if (plane < 0 || plane >= tiles.length || sx < 0 || sy < 0 || sx >= tiles[plane].length || sy >= tiles[plane][sx].length)
			{
				continue;
			}
			// The ground cell and the cell above it, as SceneMapper.groundCell and objectCell.
			int y = SceneMapper.y(plane, cell(heights, plane, sx, sy));
			if (!known.containsKey(SceneMapper.key(worldX, y, -worldY)))
			{
				String ground = SceneMapper.groundMaterial(cell(overlays, plane, sx, sy), cell(underlays, plane, sx, sy));
				if (!offer(cells, materials, new int[]{worldX, y, -worldY}, ground, t)) { return; }
			}
			if (!known.containsKey(SceneMapper.key(worldX, y + 1, -worldY)))
			{
				Tile tile = tiles[plane][sx][sy];
				if (!offer(cells, materials, new int[]{worldX, y + 1, -worldY}, tile == null ? SceneMapper.AIR : topMaterial(tile, 0L), t)) { return; }
			}
		}
		snapshot(cells, materials, t);
	}

	/** Offsets within the radius, nearest first. */
	private int[][] ring()
	{
		if (ring == null)
		{
			List<int[]> steps = new ArrayList<>();
			for (int dx = -radius; dx <= radius; dx++)
			{
				for (int dy = -radius; dy <= radius; dy++)
				{
					if (dx * dx + dy * dy <= radius * radius) { steps.add(new int[]{dx, dy, dx * dx + dy * dy}); }
				}
			}
			steps.sort((a, b) -> Integer.compare(a[2], b[2]));
			ring = steps.toArray(new int[0][]);
		}
		return ring;
	}

	/** One object found on a tile, with what identifies it across scene loads. */
	private static final class Found
	{
		final TileObject object;
		final int impostor;
		final long signature;

		Found(TileObject object, int kind, int config, int impostor)
		{
			this.object = object;
			this.impostor = impostor;
			this.signature = signature(object.getId(), impostor, kind, config);
		}
	}

	private static long signature(int id, int impostor, int kind, int config)
	{
		return ((long) (id & 0xFFFFFF) << 33) | impostorBits(impostor)
			| ((long) kind << 7) | ((long) SceneMapper.objectType(config) << 2) | SceneMapper.objectOrientation(config);
	}

	private static long impostorBits(int impostor)
	{
		return (long) ((Math.max(-1, impostor) + 1) & 0xFFFFFF) << 9;
	}

	/** The signature without its impostor, which follows game state rather than the object. */
	private static long base(long signature)
	{
		return signature & ~(0xFFFFFFL << 9);
	}

	/**
	 * Every object and ground item in the loaded scene, all planes, in this tick. A tile already written
	 * this scene is compared and only its differences are written; returns objects written, removed,
	 * ground items, and 1 when the per-scene object budget cut it short.
	 */
	private int[] baselineScene(WorldView view, double t)
	{
		changingObjects.clear();
		int[] counts = new int[4];
		Scene scene = view.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		if (tiles == null)
		{
			return counts;
		}
		int baseX = view.getBaseX(), baseY = view.getBaseY();
		byte[][][] settings = view.getTileSettings();
		BitSet covered = new BitSet();
		JsonArray objects = new JsonArray();
		JsonArray gone = new JsonArray();
		JsonArray replaced = new JsonArray();
		JsonArray items = new JsonArray();
		List<Found> here = new ArrayList<>();
		sceneTruncated = false;
		for (int plane = 0; plane < Constants.MAX_Z; plane++)
		{
			for (int sx = 0; sx < GroundRows.SIZE; sx++)
			{
				for (int sy = 0; sy < GroundRows.SIZE; sy++)
				{
					Tile tile = GroundRows.at(tiles, plane, sx, sy);
					// Bridges shift the upper three floors into slots 0..2. The displaced
					// ground is linked from the deck and only sometimes also in slot 3.
					if (plane == 3 && GroundRows.bridge(settings, sx, sy))
					{
						Tile below = GroundRows.physical(tiles, settings, 0, sx, sy);
						if (below != null)
						{
							tile = below;
							covered.set(sx * GroundRows.SIZE + sy);
						}
					}
					int worldX = baseX + sx, worldY = baseY + sy;
					long tileKey = SceneMapper.key(worldX, plane, worldY);
					long[] before = sceneObjects.get(tileKey);
					if (tile == null && before == null) { continue; }
					here.clear();
					if (tile != null)
					{
						anchoredObjects(tile, sx, sy, here);
						items(tile, worldX, worldY, plane, items, counts);
					}
					long[] now = new long[here.size()];
					for (int i = 0; i < now.length; i++) { now[i] = here.get(i).signature; }
					Arrays.sort(now);
					boolean same = before == null ? now.length == 0 : Arrays.equals(before, now);
					if (!same && counts[0] + now.length > MAX_SCENE_OBJECTS)
					{
						sceneTruncated = true;
						continue;
					}
					for (Found found : here) { watchObject(found, worldX, worldY, plane); }
					if (same) { continue; }
					if (before != null)
					{
						for (long old : before)
						{
							if (Arrays.binarySearch(now, old) < 0) { gone.add(entry(base(old), worldX, worldY, plane)); counts[1]++; }
						}
					}
					for (Found found : here)
					{
						if (before != null && Arrays.binarySearch(before, found.signature) >= 0) { continue; }
						// A changed look on a previously seen tile starts now, not at the scene's start.
						JsonArray target = containsBase(before, found.signature) ? replaced : objects;
						target.add(entry(found.signature, worldX, worldY, plane));
						counts[0]++;
					}
					if (now.length == 0) { sceneObjects.remove(tileKey); }
					else { sceneObjects.put(tileKey, now); }
				}
			}
		}
		counts[3] = sceneTruncated ? 1 : 0;
		for (JsonObject ground : GroundRows.of(view, session.dimension))
		{
			if (!sceneTruncated) { GroundRows.markBridgeObjects(ground, covered); }
			if (!emit(RowTypes.GROUND, t, ground, PLAYER)) { return counts; }
		}
		// Removals first: an object whose look changed is written as gone and then as it stands now.
		if (!emitObjects("despawned", gone, t) || !emitObjects("spawned", replaced, t)
			|| !emitObjects("baseline", objects, t)) { return counts; }
		emitItems(view, items, t);
		return counts;
	}

	/** A tile's objects; a game object is listed only on the tile it is anchored on. */
	private void anchoredObjects(Tile tile, int sx, int sy, List<Found> here)
	{
		GameObject[] gameObjects = tile.getGameObjects();
		if (gameObjects != null)
		{
			for (GameObject object : gameObjects)
			{
				if (object == null) { continue; }
				Point min = object.getSceneMinLocation();
				if (min != null && (min.getX() != sx || min.getY() != sy)) { continue; }
				here.add(new Found(object, KIND_GAME, object.getConfig(), impostor(object.getId())));
			}
		}
		WallObject wall = tile.getWallObject();
		if (wall != null) { here.add(new Found(wall, KIND_WALL, wall.getConfig(), impostor(wall.getId()))); }
		GroundObject ground = tile.getGroundObject();
		if (ground != null) { here.add(new Found(ground, KIND_GROUND, ground.getConfig(), impostor(ground.getId()))); }
		DecorativeObject decoration = tile.getDecorativeObject();
		if (decoration != null) { here.add(new Found(decoration, KIND_DECORATIVE, decoration.getConfig(), impostor(decoration.getId()))); }
	}

	private static void items(Tile tile, int worldX, int worldY, int plane, JsonArray items, int[] counts)
	{
		List<TileItem> ground = tile.getGroundItems();
		if (ground == null) { return; }
		for (TileItem item : ground)
		{
			if (item == null || counts[2] >= MAX_SCENE_ITEMS) { continue; }
			items.add(itemEntry(worldX, worldY, plane, item));
			counts[2]++;
		}
	}

	/** [x, y, plane, item id, quantity]. */
	private static JsonArray itemEntry(int worldX, int worldY, int plane, TileItem item)
	{
		JsonArray entry = new JsonArray();
		entry.add(worldX);
		entry.add(worldY);
		entry.add(plane);
		entry.add(item.getId());
		entry.add(item.getQuantity());
		return entry;
	}

	/** The scene's ground items; the first row's box replaces what an earlier load held there. */
	private void emitItems(WorldView view, JsonArray items, double t)
	{
		int from = 0;
		do
		{
			JsonArray chunk = chunk(items, from);
			JsonObject payload = scenePayload();
			payload.addProperty("scope", from == 0 ? "scene" : "baseline");
			if (from == 0)
			{
				payload.addProperty("base_x", view.getBaseX());
				payload.addProperty("base_y", view.getBaseY());
				payload.addProperty("size", Constants.SCENE_SIZE);
			}
			payload.add("items", chunk);
			if (!emit("osrs.ground_items", t, payload, PLAYER)) { return; }
			from += OBJECT_CHUNK;
		}
		while (from < items.size());
	}

	public void itemChanged(Tile tile, TileItem item, boolean spawned)
	{
		if (!opened() || tile == null || item == null) { return; }
		WorldPoint at = tile.getWorldLocation();
		if (at == null) { return; }
		double t = session.time();
		if (objectEvents >= MAX_OBJECT_EVENTS) { stop("object event limit", true); return; }
		JsonObject payload = scenePayload();
		payload.addProperty("scope", spawned ? "spawned" : "despawned");
		JsonArray items = new JsonArray();
		items.add(itemEntry(at.getX(), at.getY(), at.getPlane(), item));
		payload.add("items", items);
		if (emit("osrs.ground_items", t, payload, PLAYER)) { objectEvents++; }
	}

	/** A game object's anchor is its own tile. Removal uses the original identity, without the impostor. */
	private static JsonObject entry(long signature, int worldX, int worldY, int plane)
	{
		int kind = (int) ((signature >>> 7) & 3);
		JsonObject entry = new JsonObject();
		entry.addProperty("x", worldX);
		entry.addProperty("y", worldY);
		entry.addProperty("plane", plane);
		entry.addProperty("id", (int) ((signature >>> 33) & 0xFFFFFF));
		entry.addProperty("kind", kind);
		entry.addProperty("type", (int) ((signature >>> 2) & 31));
		entry.addProperty("orientation", (int) (signature & 3));
		int impostor = (int) ((signature >>> 9) & 0xFFFFFF) - 1;
		if (impostor >= 0) { entry.addProperty("impostor_id", impostor); }
		if (kind == KIND_GAME)
		{
			entry.addProperty("anchor_x", worldX);
			entry.addProperty("anchor_y", worldY);
		}
		return entry;
	}

	// -1 is a changing object with no visible form right now. It must stay under observation.
	private static final int STATIC_OBJECT = -2;

	private int impostor(int objectId)
	{
		try
		{
			ObjectComposition definition = client.getObjectDefinition(objectId);
			if (definition == null || definition.getImpostorIds() == null)
			{
				return STATIC_OBJECT;
			}
			ObjectComposition impostor = definition.getImpostor();
			return impostor == null ? -1 : impostor.getId();
		}
		catch (RuntimeException e)
		{
			return STATIC_OBJECT;
		}
	}

	private static final class ChangingObject
	{
		final Set<WorldPoint> tiles = new LinkedHashSet<>();
		int shown;
	}

	private void watchObject(Found found, int x, int y, int plane)
	{
		if (found.impostor == STATIC_OBJECT) { return; }
		ChangingObject group = changingObjects.computeIfAbsent(found.object.getId(), ignored -> new ChangingObject());
		// A second copy can spawn after a change, before the other copies have been sampled.
		group.shown = group.tiles.isEmpty() || group.shown == found.impostor ? found.impostor : STATIC_OBJECT;
		group.tiles.add(new WorldPoint(x, y, plane));
	}

	private void forgetObject(int id, int x, int y, int plane)
	{
		ChangingObject group = changingObjects.get(id);
		if (group == null) { return; }
		long[] remaining = sceneObjects.get(SceneMapper.key(x, plane, y));
		if (remaining != null)
		{
			for (long value : remaining) { if (value >>> 33 == id) { return; } }
		}
		group.tiles.remove(new WorldPoint(x, y, plane));
		if (group.tiles.isEmpty()) { changingObjects.remove(id); }
	}

	/** A transform changes the visible model without spawning a new TileObject. Keep its original identity. */
	private void changedImpostors(double t)
	{
		if (changingObjects.isEmpty()) { return; }
		JsonArray gone = new JsonArray(), shown = new JsonArray();
		for (Map.Entry<Integer, ChangingObject> group : changingObjects.entrySet())
		{
			int id = group.getKey(), look = impostor(id);
			ChangingObject object = group.getValue();
			if (look == STATIC_OBJECT || look == object.shown) { continue; }
			object.shown = look;
			for (WorldPoint tile : object.tiles)
			{
				int x = tile.getX(), y = tile.getY(), plane = tile.getPlane();
				long[] held = sceneObjects.get(SceneMapper.key(x, plane, y));
				if (held == null) { continue; }
				boolean changed = false;
				for (int i = 0; i < held.length; i++)
				{
					long old = held[i];
					if (old >>> 33 != id) { continue; }
					long next = base(old) | impostorBits(look);
					if (next == old) { continue; }
					if (objectEvents + 2 > MAX_OBJECT_EVENTS) { stop("object event limit", true); return; }
					objectEvents += 2;
					gone.add(entry(base(old), x, y, plane));
					shown.add(entry(next, x, y, plane));
					held[i] = next;
					changed = true;
				}
				if (changed) { Arrays.sort(held); }
			}
		}
		if (emitObjects("despawned", gone, t)) { emitObjects("spawned", shown, t); }
	}

	private boolean emitObjects(String scope, JsonArray objects, double t)
	{
		for (int from = 0; from < objects.size(); from += OBJECT_CHUNK)
		{
			JsonArray chunk = chunk(objects, from);
			JsonObject payload = scenePayload();
			payload.addProperty("scope", scope);
			payload.add("objects", chunk);
			if (!emit(RowTypes.OBJECT, t, payload, PLAYER))
			{
				return false;
			}
			if ("baseline".equals(scope)) { objectCount += chunk.size(); }
		}
		return true;
	}

	private static JsonArray chunk(JsonArray all, int from)
	{
		JsonArray chunk = new JsonArray();
		for (int i = from; i < Math.min(all.size(), from + OBJECT_CHUNK); i++) { chunk.add(all.get(i)); }
		return chunk;
	}

	private boolean offer(List<int[]> cells, List<String> materials, int[] cell, String material, double t)
	{
		if (known.size() + cells.size() >= MAX_CELLS)
		{
			// Cells stop here; the recording goes on, the game's own map covers the ground.
			cellLimit = true;
			snapshot(cells, materials, t);
			return false;
		}
		cells.add(cell);
		materials.add(material);
		if (cells.size() == SNAPSHOT_CHUNK)
		{
			return snapshot(cells, materials, t);
		}
		return true;
	}

	private boolean snapshot(List<int[]> cells, List<String> materials, double t)
	{
		if (cells.isEmpty())
		{
			return true;
		}
		JsonArray list = new JsonArray();
		for (int i = 0; i < cells.size(); i++)
		{
			JsonArray cell = new JsonArray();
			cell.add(cells.get(i)[0]);
			cell.add(cells.get(i)[1]);
			cell.add(cells.get(i)[2]);
			cell.add(materials.get(i));
			list.add(cell);
		}
		JsonObject payload = scenePayload();
		payload.addProperty("coverage", "observed-cells");
		payload.add("cells", list);
		if (!emit(RowTypes.SNAPSHOT, t, payload, PLAYER))
		{
			return false;
		}
		for (int i = 0; i < cells.size(); i++)
		{
			known.put(SceneMapper.key(cells.get(i)), materials.get(i));
		}
		cells.clear();
		materials.clear();
		return true;
	}

	private String topMaterial(Tile tile, long exclude)
	{
		GameObject[] objects = tile.getGameObjects();
		if (objects != null)
		{
			for (int i = objects.length - 1; i >= 0; i--)
			{
				String material = name(objects[i], exclude);
				if (material != null) { return material; }
			}
		}
		String material = name(tile.getWallObject(), exclude);
		if (material == null) { material = name(tile.getDecorativeObject(), exclude); }
		if (material == null) { material = name(tile.getGroundObject(), exclude); }
		return material == null ? SceneMapper.AIR : material;
	}

	private String name(TileObject object, long exclude)
	{
		return object == null || (exclude != 0L && object.getHash() == exclude) ? null : name(object);
	}

	private String name(TileObject object)
	{
		try
		{
			ObjectComposition definition = client.getObjectDefinition(object.getId());
			if (definition == null)
			{
				return null;
			}
			if (definition.getImpostorIds() != null)
			{
				ObjectComposition impostor = definition.getImpostor();
				if (impostor != null)
				{
					definition = impostor;
				}
			}
			return SceneMapper.objectMaterial(definition.getName());
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	/** The deck and its displaced ground can both report plane 0. Only the linked tile is underneath. */
	private static int objectPlane(WorldView view, Tile tile, WorldPoint at)
	{
		if (at.getPlane() != 0) { return at.getPlane(); }
		int x = at.getX() - view.getBaseX(), y = at.getY() - view.getBaseY();
		byte[][][] settings = view.getTileSettings();
		if (!GroundRows.bridge(settings, x, y)) { return 0; }
		Scene scene = view.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		return tiles != null && GroundRows.physical(tiles, settings, 0, x, y) == tile ? 3 : 0;
	}

	public void objectChanged(Tile tile, TileObject object, boolean spawned)
	{
		if (!opened() || tile == null || object == null)
		{
			return;
		}
		double t = session.time();
		if (checkLimit(t))
		{
			return;
		}
		Player me = client.getLocalPlayer();
		WorldView view = client.getTopLevelWorldView();
		seeBoats(view);
		if (boats)
		{
			// An object on deck sits in the boat's own tiles, far off the map: the boat's scene is written again.
			WorldView own = object.getWorldView();
			if (own != null && own != view && !own.isTopLevel())
			{
				boatsChanged.add(own.getId());
				return;
			}
		}
		WorldPoint at = tile.getWorldLocation();
		if (me == null || view == null || at == null || me.getWorldLocation() == null)
		{
			return;
		}
		int kind = object instanceof WallObject ? KIND_WALL : object instanceof GroundObject ? KIND_GROUND
			: object instanceof DecorativeObject ? KIND_DECORATIVE : KIND_GAME;
		int config = object instanceof GameObject ? ((GameObject) object).getConfig()
			: object instanceof WallObject ? ((WallObject) object).getConfig()
			: object instanceof GroundObject ? ((GroundObject) object).getConfig()
			: object instanceof DecorativeObject ? ((DecorativeObject) object).getConfig() : 0;
		int anchorX = at.getX(), anchorY = at.getY();
		if (object instanceof GameObject && ((GameObject) object).getSceneMinLocation() != null)
		{
			anchorX = view.getBaseX() + ((GameObject) object).getSceneMinLocation().getX();
			anchorY = view.getBaseY() + ((GameObject) object).getSceneMinLocation().getY();
		}
		Found found = new Found(object, kind, config, impostor(object.getId()));
		int plane = objectPlane(view, tile, at);
		long tileKey = SceneMapper.key(anchorX, plane, anchorY);
		if (transition(tileKey, found.signature, spawned))
		{
			if (spawned) { watchObject(found, anchorX, anchorY, plane); }
			else { forgetObject(object.getId(), anchorX, anchorY, plane); }
			if (objectEvents >= MAX_OBJECT_EVENTS)
			{
				stop("object event limit", true);
				return;
			}
			JsonObject payload = scenePayload();
			payload.addProperty("scope", spawned ? "spawned" : "despawned");
			JsonArray objects = new JsonArray();
			objects.add(entry(found.signature, anchorX, anchorY, plane));
			payload.add("objects", objects);
			if (emit(RowTypes.OBJECT, t, payload, PLAYER)) { objectEvents++; }
		}
		if (plane != at.getPlane()) { return; } // A change underneath does not change the deck's material.
		WorldPoint mine = onMap(me);
		int dx = at.getX() - mine.getX();
		int dy = at.getY() - mine.getY();
		boolean nearby = at.getPlane() == mine.getPlane() && dx * dx + dy * dy <= radius * radius;
		int height = tileHeight(view, at);
		int[] cell = SceneMapper.objectCell(at.getX(), at.getY(), at.getPlane(), height);
		long key = SceneMapper.key(cell);
		String after = topMaterial(tile, spawned ? 0L : object.getHash());
		String before = known.get(key);
		if (before == null)
		{
			if (!nearby || cellLimit)
			{
				return;
			}
			// The callback follows the mutation: the before state is what stood there without the newcomer.
			before = spawned ? topMaterial(tile, object.getHash()) : topMaterial(tile, 0L);
			List<int[]> cells = new ArrayList<>();
			List<String> materials = new ArrayList<>();
			cells.add(cell);
			materials.add(before);
			if (!snapshot(cells, materials, t))
			{
				return;
			}
		}
		if (before.equals(after))
		{
			return;
		}
		if (eventCount >= MAX_EVENTS)
		{
			stop("event limit", true);
			return;
		}
		JsonObject payload = new JsonObject();
		boolean removal = SceneMapper.AIR.equals(after);
		payload.addProperty("kind", removal ? "block.break" : "block.place");
		payload.addProperty("summary", (removal ? "Removed " : "Placed ") + (removal ? before : after));
		payload.addProperty("dimension", session.dimension);
		JsonObject position = new JsonObject();
		position.addProperty("x", cell[0]);
		position.addProperty("y", cell[1]);
		position.addProperty("z", cell[2]);
		payload.add("at", position);
		payload.addProperty("before", before);
		payload.addProperty("after", after);
		payload.add("actors", new JsonArray());
		payload.add("observed_cause", JsonNull.INSTANCE);
		payload.addProperty("object_id", object.getId());
		payload.addProperty("plane", at.getPlane());
		if (emit("world.event", t, payload, PLAYER))
		{
			eventCount++;
			known.put(key, after);
		}
	}

	private static boolean containsBase(long[] held, long signature)
	{
		if (held == null) { return false; }
		for (long value : held) { if (base(value) == base(signature)) { return true; } }
		return false;
	}

	/** Update a tile's written objects; false when the change is already written (or a despawn of nothing written). */
	private boolean transition(long tileKey, long signature, boolean spawned)
	{
		long[] held = sceneObjects.get(tileKey);
		if (spawned)
		{
			if (containsBase(held, signature)) { return false; }
			long[] next = held == null ? new long[]{signature} : Arrays.copyOf(held, held.length + 1);
			next[next.length - 1] = signature;
			Arrays.sort(next);
			sceneObjects.put(tileKey, next);
			return true;
		}
		if (held == null) { return false; }
		for (int i = 0; i < held.length; i++)
		{
			if (base(held[i]) != base(signature)) { continue; }
			long[] next = new long[held.length - 1];
			System.arraycopy(held, 0, next, 0, i);
			System.arraycopy(held, i + 1, next, i, held.length - i - 1);
			if (next.length == 0) { sceneObjects.remove(tileKey); }
			else { sceneObjects.put(tileKey, next); }
			return true;
		}
		return false;
	}

	private boolean checkLimit(double t)
	{
		String limit = t >= maxSeconds ? "time limit"
			: eventCount >= MAX_EVENTS ? "event limit"
			: poseCount >= MAX_POSES ? "pose limit" : "";
		if (!limit.isEmpty())
		{
			stop(limit, true);
			return true;
		}
		return false;
	}

	public boolean exhausted()
	{
		return !recording && !reason.isEmpty();
	}

	private void stop(String why, boolean planned)
	{
		if (!recording)
		{
			return;
		}
		finish(why, false, planned);
	}

	private static JsonObject endPayload(String dimension, boolean openStudio, String reason, boolean planned)
	{
		JsonObject payload = new JsonObject();
		payload.addProperty("scope", "recording");
		payload.addProperty("dimension", dimension);
		if (openStudio)
		{
			payload.addProperty("open_studio", true);
		}
		if (reason != null && !reason.isEmpty())
		{
			payload.addProperty("reason", reason);
			if (!planned)
			{
				payload.addProperty("interrupted", true);
			}
		}
		return payload;
	}

	public synchronized CompletableFuture<Void> finish(String why, boolean openStudio, boolean planned)
	{
		if (finishing != null)
		{
			return finishing;
		}
		recording = false;
		sealedAt = armed ? 0 : session.time();
		reason = why == null ? "" : why;
		if (armed)
		{
			armed = false;
			statusLine = "Recording cancelled before the first scene.";
			opened.complete(null);
			finishing = CompletableFuture.completedFuture(null);
			return finishing;
		}
		statusLine = openStudio ? "Saving the last moments" : "Finishing";
		JsonObject payload = endPayload(session.dimension, openStudio, reason, planned);
		boolean queued = emit("mccr.capture_end", sealedAt, payload, PLAYER, true);
		CompletableFuture<Void> done = queued
			? recorder.finish()
			: CompletableFuture.failedFuture(new IllegalStateException("Could not add the recording end record."));
		if (openStudio)
		{
			done = done.thenCompose(ignored -> recorder.openStudio());
		}
		finishing = done.whenComplete((ignored, throwable) ->
		{
			if (throwable == null)
			{
				statusLine = "Recording saved";
			}
			else
			{
				String message = throwable.getCause() != null && throwable.getCause().getMessage() != null
					? throwable.getCause().getMessage()
					: String.valueOf(throwable.getMessage());
				statusLine = "Could not save: " + message;
			}
		});
		return finishing;
	}
}
