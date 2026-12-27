package gg.embertide.runelite.viewer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Animation;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.TextureProvider;

/** Client-thread side of the window. Keep a moving neighbourhood, even for a multi-hour recording. */
final class FloatingScene
{
	private static final String NO_GROUND = "No ground in this recording, so only figures and objects are shown.";
	private static final String PARTIAL_GROUND = "This recording saved the floor only near where you walked.";
	private static final int MAX_ACTORS = 48, MAX_OBJECTS = 768;
	// A paved plaza can have a separate mesh on every tile. Keep those tiles
	// independent of ordinary scenery, still subject to the shared face budget.
	private static final int MAX_UNDER_BRIDGE = 1024;
	private static final long MESH_BUDGET = 24L * 1024 * 1024;
	private static final long CAPTURE_NANOS = 3_000_000L;
	private static final List<Block> BLOCKS = centreFirst();
	private final Client client;
	private final CacheModels models;
	private final Map<FloorKey, ReplayFloor> floor = new LinkedHashMap<>(64, .75f, true);
	private final Map<Object, Pose> meshes = new LinkedHashMap<>(128, .75f, true);
	private final Map<Recording.Scenery, FloatingFrame.Instance> placed = new IdentityHashMap<>();
	private final Map<Integer, ReplayMesh.Texture> textures = new HashMap<>();
	private final Map<Integer, Long> retry = new HashMap<>();
	private final List<List<Recording.Scenery>> paving = new ArrayList<>(), rim = new ArrayList<>();
	private final List<List<Recording.Scenery>> nearby = new ArrayList<>(), distant = new ArrayList<>();
	private final List<ReplayBoat.Placement> boats = new ArrayList<>();
	private Recording.Scene scene;
	private final Map<Recording.Scene, Layers> layers = new LinkedHashMap<>(4, .75f, true);
	private Layers current, warming;
	private int warmX, warmY, warmPlane, warmBlock, warmTrack;
	private boolean warmBridge, wide;
	private Iterator<Recording.Actor> crowd;
	private int warmed;
	private int arrivalPasses;
	private final List<List<Recording.Scenery>> warmUpper = new ArrayList<>();
	private int blockX, blockY, plane = -1;
	private long bytes, deadline;
	private int pending, copies, missingCopies, faces, cursor, textureLoads;
	private boolean firstCopy;
	private double brightness = ReplayRaster.DEFAULT_BRIGHTNESS;
	private String status = "";

	FloatingScene(Client client)
	{
		this.client = client;
		models = new CacheModels(client);
	}

	String status() { return status; }
	boolean pending() { return pending > 0; }

	FloatingFrame capture(Recording recording, double time, ReplayCamera camera)
	{
		Recording.Scene now = recording.sceneAt(time);
		Recording.Sample origin = now.origin(time);
		if (now != scene)
		{
			scene = now;
			current = layers(now, recording.revision);
			plane = -1;
		}
		pending = faces = missingCopies = 0;
		if (origin == null)
		{
			status = "No actors at this point. Try another moment.";
			return null;
		}
		models.snapshotGround(scene);
		// Reserve independent work for new actors, moving poses and scenery. In a busy
		// scene the nearest actors can change pose every single frame.
		beginGroup(5);
		textureLoads = 3;
		deadline = System.nanoTime() + CAPTURE_NANOS;
		int bx = (int) Math.floor((origin.x + camera.x) / ReplayFloor.SIZE);
		int by = (int) Math.floor((origin.y + camera.y) / ReplayFloor.SIZE);
		boolean expand = camera.distance >= 3300 || camera.pitch < 220;
		boolean moved = bx != blockX || by != blockY || origin.plane != plane || wide != expand;
		if (moved)
		{
			placed.clear();
			if (plane != origin.plane || Math.abs(bx - blockX) > 1 || Math.abs(by - blockY) > 1)
			{
				arrivalPasses = 8;
			}
			wide = expand;
			paving.clear();
			rim.clear();
			blockX = bx;
			blockY = by;
			plane = origin.plane;
			nearby.clear();
			distant.clear();
		}

		TextureProvider provider = client.getTextureProvider();
		if (provider != null && provider.getBrightness() != brightness)
		{
			brightness = provider.getBrightness();
			textures.clear();
		}
		// Copy the texture table after populating it. Texture pixels are private and never mutated.
		Map<Integer, ReplayMesh.Texture> table = new HashMap<>();
		placeBoats(origin, time);
		FloatingFrame frame = new FloatingFrame(origin.x, origin.y, standingHeight(origin.x, origin.y), camera, table, brightness);
		actors(recording, time, origin, camera, frame);
		worldEffects(time, origin, camera, frame);
		if (models.deferred()) pending++;
		if (!boats.isEmpty())
		{
			beginGroup(4);
			for (ReplayBoat.Placement boat : boats)
			{
				frame.decks.add(boat);
				boat.floor().textures.forEach(this::texture);
				for (Recording.Scenery object : boat.look.objects)
				{
					if (frame.objectCount() >= MAX_OBJECTS || faces > 225_000) break;
					placeObject(object, boat, time, frame);
				}
			}
			if (models.deferred()) pending++;
		}
		for (Block block : BLOCKS)
		{
			if (wide || block.visible(scene.terrain, bx, by, plane))
			{
				patch(frame, bx + block.dx, by + block.dy, moved, block.ring);
			}
		}
		beginGroup(4);
		// Paving and dense floor decorations can be the entire visible surface.
		// Wait only for the central blocks and never for an optional texture or the rim.
		int before = missingCopies;
		scenery(paving, time, frame);
		if (before == missingCopies && !models.deferred()) arrivalPasses = 0;
		if (arrivalPasses > 0)
		{
			arrivalPasses--;
			frame.loadingGround = true;
		}
		scenery(rim, time, frame);
		scenery(nearby, time, frame);
		drops(time, origin, camera, frame);
		scenery(distant, time, frame);
		if (models.deferred()) pending++;
		frame.sky = recording.skyAt(time);
		int cycle = (int) Math.floor(time * 50 + 1e-7);
		textures.forEach((id, texture) -> table.put(id, texture.at(cycle)));
		status = frame.actors.size() + (frame.actors.size() == 1 ? " actor · " : " actors · ")
			+ frame.objectCount() + (frame.objectCount() == 1 ? " object" : " objects")
			+ (pending > 0 ? " · Loading nearby models" : "")
			+ (!scene.terrain.recorded() ? "\n" + NO_GROUND : scene.terrain.sampled ? "\n" + PARTIAL_GROUND : "")
			+ (scene.terrain.truncated ? "\nPart of the ground was too large to load." : "")
			+ (models.lastProblem().isEmpty() ? "" : "\n" + models.lastProblem());
		return frame;
	}

	private void drops(double time, Recording.Sample origin, ReplayCamera camera, FloatingFrame frame)
	{
		int attempts = 0;
		for (List<Recording.Drop> track : scene.drops)
		{
			if (attempts >= 12 || faces >= 225_000) break;
			Recording.Drop item = Recording.at(track, time);
			if (item == null || item.end <= time || item.plane != plane) continue;
			double x = item.x + .5, y = item.y + .5;
			if (Math.abs(x - origin.x - camera.x) > 16 || Math.abs(y - origin.y - camera.y) > 16) continue;
			attempts++;
			Model base = models.drop(item);
			if (base == null) continue;
			ReplayMesh mesh = mesh(base, base, null, 0, null, 0, 128, 128);
			if (mesh == null || faces + mesh.faceCount() > 225_000) continue;
			frame.drops.add(new FloatingFrame.Instance(mesh, x, y, standingHeight(x, y), 0));
			faces += mesh.faceCount();
		}
	}

	private void beginGroup(int limit)
	{
		models.beginTick(limit);
		copies = limit;
		firstCopy = true;
	}

	private static final class FloorKey
	{
		final Terrain terrain;
		final long block;

		FloorKey(Terrain terrain, long block) { this.terrain = terrain; this.block = block; }
		@Override public int hashCode() { return 31 * System.identityHashCode(terrain) + Long.hashCode(block); }
		@Override public boolean equals(Object other)
		{
			return other instanceof FloorKey && terrain == ((FloorKey) other).terrain && block == ((FloorKey) other).block;
		}
	}

	private static final class Layers
	{
		final Recording.Scene scene;
		final BridgeScenery bridge;
		final KeptScenery kept;

		Layers(Client client, Recording.Scene scene, int revision)
		{
			this.scene = scene;
			bridge = new BridgeScenery(client, scene, revision);
			kept = new KeptScenery(client, scene, revision);
		}
	}

	private Layers layers(Recording.Scene target, int revision)
	{
		Layers result = layers.get(target);
		if (result == null)
		{
			if (layers.size() == 2) layers.remove(layers.keySet().iterator().next());
			layers.put(target, result = new Layers(client, target, revision));
		}
		return result;
	}

	private void patch(FloatingFrame frame, int x, int y, boolean moved, int ring)
	{
		if (moved)
		{
			List<List<Recording.Scenery>> tracks = current.bridge.tracks(x, y, plane);
			if (tracks != null)
			{
				int decorations = 0;
				// Instanced arenas can use changing floor decorations for the playing surface.
				// Ordinary outdoor patches of flowers or grass should never delay a teleport.
				if (ring < 2 && scene.terrain.instance)
				{
					for (List<Recording.Scenery> track : tracks) if (track.get(0).type == 22) decorations++;
				}
				for (List<Recording.Scenery> track : tracks)
				{
					if (displaced(track.get(0))) (ring < 2 ? paving : rim).add(track);
					else if (decorations >= 32 && track.get(0).type == 22) paving.add(track);
					else if (ring < 2) nearby.add(track);
					else if (ring == 2 || wide) distant.add(track);
				}
			}
			if (ring <= 2 || wide) current.kept.append(x, y, plane, ring < 2 ? nearby : distant);
		}
		if (!scene.terrain.recorded()) return;
		FloorKey key = new FloorKey(scene.terrain, Recording.Scene.block(x, y, plane));
		ReplayFloor patch = floor.get(key);
		if (patch == null)
		{
			// The worker can draw every patch on the very first seek, without making
			// the client build a whole neighbourhood during one tick.
			int tx = x * ReplayFloor.SIZE, ty = y * ReplayFloor.SIZE;
			patch = ring == 0 ? new ReplayFloor(scene.terrain, tx, ty, plane)
				: ReplayFloor.deferred(scene.terrain, tx, ty, plane);
			if (floor.size() >= 64) floor.remove(floor.keySet().iterator().next());
			floor.put(key, patch);
		}
		patch.textures.forEach(this::texture);
		frame.floor.add(patch);
	}

	private static final class Block
	{
		final int dx, dy, ring;

		Block(int dx, int dy)
		{
			this.dx = dx;
			this.dy = dy;
			ring = Math.max(Math.abs(dx), Math.abs(dy));
		}

		// Finish the edge of a raised floor in wide views without extending the
		// normal 5 by 5 neighbourhood for every other prop and patch of ground.
		boolean visible(Terrain terrain, int bx, int by, int plane)
		{
			return ring <= 2 || plane == 0 && terrain.hasBridgeInPatch(
				(bx + dx) * ReplayFloor.SIZE, (by + dy) * ReplayFloor.SIZE);
		}
	}

	private static List<Block> centreFirst()
	{
		List<Block> blocks = new ArrayList<>();
		for (int x = -3; x <= 3; x++)
		{
			for (int y = -3; y <= 3; y++) blocks.add(new Block(x, y));
		}
		blocks.sort(Comparator.comparingInt(b -> b.ring));
		return blocks;
	}

	// A teleport across the surface need not start a new recording scene. Look through
	// the next few tick positions, not every 20 ms movement sample or every actor.
	static Recording.Sample nextJump(Recording.Scene scene, double time)
	{
		Recording.Actor player = scene.actors.get("player");
		if (player == null) return null;
		int at = Recording.floor(player.poses, time);
		if (at < 0) return null;
		Recording.Sample here = player.poses.get(at);
		for (int i = at + 1; i < player.poses.size() && i <= at + 8; i++)
		{
			Recording.Sample next = player.poses.get(i);
			if (next.t > time + 2) break;
			if (next.plane != here.plane || Math.abs(next.x - here.x) >= 24 || Math.abs(next.y - here.y) >= 24)
			{
				return next;
			}
		}
		return null;
	}

	void prewarm(Recording recording, double time, long tickStart)
	{
		prewarm(recording, time, tickStart, true);
	}

	// The render worker can be busy for several ticks. Use spare client time for
	// the next jump, or the current destination when paused or scrubbing.
	void prewarm(Recording recording, double time, long tickStart, boolean playing)
	{
		long now = System.nanoTime();
		if (now - tickStart >= CAPTURE_NANOS || scene == null) return;
		Recording.Scene target = recording.sceneAt(time);
		Recording.Sample next = playing ? nextJump(target, time) : null;
		if (playing && recording.scenes.size() > 1)
		{
			int at = recording.scenes.indexOf(target) + 1;
			if (at < recording.scenes.size())
			{
				Recording.Scene following = recording.scenes.get(at);
				if (following.start <= time + 2 && (next == null || following.start <= next.t))
				{
					Recording.Sample arrival = following.origin(following.start);
					if (arrival != null)
					{
						target = following;
						next = arrival;
					}
				}
			}
		}
		if (next == null && !pending() && target == scene) return;
		if (next == null && target != scene) next = target.origin(time);
		int level = next == null ? plane : next.plane;
		if (level < 0) return;
		int bx = next == null ? blockX : (int) Math.floor(next.x / ReplayFloor.SIZE);
		int by = next == null ? blockY : (int) Math.floor(next.y / ReplayFloor.SIZE);
		if (warming == null || warming.scene != target || bx != warmX || by != warmY || level != warmPlane)
		{
			warming = layers(target, recording.revision);
			warmX = bx;
			warmY = by;
			warmPlane = level;
			crowd = next != null && next.t > time ? target.actors.values().iterator() : null;
			warmed = 0;
			warmBlock = warmTrack = 0;
			warmUpper.clear();
			warmBridge = level == 0;
		}
		long until = Math.min(now + 1_500_000L, tickStart + CAPTURE_NANOS);
		// Once the paving and central props have priority, spend at most one
		// native build per spare tick on figures that will arrive with the player.
		if (crowd != null && !warmBridge && warmBlock >= 1 && next != null && next.t > time)
		{
			warmActor(recording, next, until);
		}
		if (warmBlock == BLOCKS.size() || System.nanoTime() >= until) return;
		int remaining = 4;
		models.beginTick(remaining);
		for (int i = 0; i < 384 && warmBlock < BLOCKS.size() && remaining > 0 && System.nanoTime() < until; i++)
		{
			Block block = BLOCKS.get(warmBlock);
			int x = bx + block.dx, y = by + block.dy;
			boolean visit = warmBridge ? target.terrain.hasBridgeInPatch(x * ReplayFloor.SIZE, y * ReplayFloor.SIZE)
				: block.ring <= 2;
			List<List<Recording.Scenery>> tracks = visit ? warming.bridge.tracks(x, y, level) : null;
			int count = tracks == null ? 0 : tracks.size();
			if (!warmBridge && visit && warmTrack == count && warmUpper.isEmpty())
			{
				warming.kept.append(x, y, level, warmUpper);
			}
			if (warmTrack >= count + warmUpper.size())
			{
				warmBlock++;
				warmTrack = 0;
				warmUpper.clear();
				if (warmBridge && warmBlock == BLOCKS.size())
				{
					warmBridge = false;
					warmBlock = 0;
				}
				continue;
			}
			List<Recording.Scenery> track = warmTrack < count ? tracks.get(warmTrack) : warmUpper.get(warmTrack - count);
			Recording.Scenery object = Recording.at(track, next == null ? time : next.t);
			if (object != null && object.present && (level == 0 && object.plane == 3) == warmBridge)
			{
				Model base = models.scenery(object);
				if (models.deferred() || System.nanoTime() >= until) break;
				if (base != null && object.animation < 0 && !meshes.containsKey(base))
				{
					Definitions.ObjectDef def = models.definition(object.id);
					if (System.nanoTime() >= until) break;
					if (def != null && def.animation < 0)
					{
						remember(base, new Pose(base, null, 0, null, 0, new ReplayMesh(base, 128, 128)));
						remaining--;
					}
				}
			}
			warmTrack++;
		}
	}

	private void warmActor(Recording recording, Recording.Sample next, long until)
	{
		for (int i = 0; i < 32 && warmed < 12 && crowd.hasNext() && System.nanoTime() < until; i++)
		{
			Recording.Actor actor = crowd.next();
			if ("player".equals(actor.id) || meshes.containsKey(actor)) continue;
			Recording.Sample sample = actor.sample(next.t);
			if (sample == null || sample.plane != next.plane || Math.abs(sample.x - next.x) > 16
				|| Math.abs(sample.y - next.y) > 16) continue;
			Recording.Appearance look = recording.appearance(actor.id, next.t);
			int npc = models.npcId(actor, sample, look);
			int visiblePending = pending;
			beginGroup(1);
			firstCopy = false;
			deadline = until;
			warmed++;
			actorMesh(actor, sample, look, npc, next.t);
			pending = visiblePending;
			return;
		}
	}

	private void placeBoats(Recording.Sample origin, double time)
	{
		boats.clear();
		for (List<ReplayBoat> track : scene.boats.values())
		{
			ReplayBoat boat = Recording.at(track, time);
			ReplayBoat.Pose pose = boat == null ? null : boat.pose(time);
			if (pose == null || pose.plane != plane || Math.abs(pose.x - origin.x) > 32 || Math.abs(pose.y - origin.y) > 32) continue;
			ReplayBoat.Look look = Recording.at(boat.looks, time);
			if (look != null)
			{
				boats.add(boat.new Placement(look, pose, scene.height(pose.x, pose.y, pose.plane)));
			}
		}
		boats.sort(Comparator.comparingDouble(boat -> Math.hypot(boat.pose.x - origin.x, boat.pose.y - origin.y)));
	}

	private double standingHeight(double x, double y)
	{
		for (ReplayBoat.Placement boat : boats)
		{
			double deck = boat.deckHeight(x, y);
			if (Double.isFinite(deck)) return deck;
		}
		return scene.height(x, y, plane);
	}

	private ReplayMesh actorMesh(Recording.Actor actor, Recording.Sample sample, Recording.Appearance look, int npc, double time)
	{
		Animation action = ReplayAnimation.load(client, sample.animation);
		Model base = models.actor(look, npc, action);
		if (base == null) return null;
		Animation pose = ReplayAnimation.load(client, sample.pose);
		return mesh(actor, base, action, ReplayAnimation.frameAt(action, sample.frame, time - sample.frameStart),
			pose, ReplayAnimation.frameAt(pose, 0, time - sample.poseStart),
			npc < 0 ? 128 : models.npcWidth(npc), npc < 0 ? 128 : models.npcHeight(npc));
	}

	private void actors(Recording recording, double time, Recording.Sample origin, ReplayCamera camera, FloatingFrame frame)
	{
		List<ReplayActors.Figure> visible = ReplayActors.visible(recording, scene, origin, time, camera, models);
		int count = Math.min(MAX_ACTORS, visible.size());
		// Always prioritise the player. Rotate through the surrounding actors so slower
		// machines still advance every animation within the client-thread time budget.
		for (int i = 0; i < count; i++)
		{
			ReplayActors.Figure at = visible.get(i == 0 ? 0 : 1 + (cursor + i - 1) % (count - 1));
			Recording.Sample sample = at.sample;
			ReplayMesh mesh = actorMesh(at.actor, sample, at.appearance, at.npc, time);
			if (mesh != null)
			{
				at.instance = new FloatingFrame.Instance(mesh, sample.x, sample.y,
					standingHeight(sample.x, sample.y), sample.orientation);
				// Give short effects the same priority as their actor in a crowded scene.
				if (sample.graphic != null) at.effect = effect(sample.graphic, at.instance, time);
			}
		}
		// Rotate the animation work only. Exact depth ties must stay stable when paused.
		for (int i = 0; i < count && faces < 100_000; i++)
		{
			ReplayActors.Figure at = visible.get(i);
			if (at.instance != null)
			{
				frame.actors.add(at.instance);
				ReplayHit.collect(frame.hits, scene.hits.get(at.actor.id), at, time);
				faces += at.instance.mesh.faceCount();
				if (at.effect != null)
				{
					frame.effects.add(at.effect);
					faces += at.effect.mesh.faceCount();
				}
			}
		}
		cursor = count <= 1 ? 0 : (cursor + 1) % (count - 1);
	}

	/** Share the actor group's remaining model, copy, texture and time budgets. */
	private void worldEffects(double time, Recording.Sample origin, ReplayCamera camera, FloatingFrame frame)
	{
		int attempts = 0;
		for (List<ReplayWorldEffects.Event> slot : scene.effects.slots)
		{
			if (attempts >= ReplayWorldEffects.MAX_ATTEMPTS || faces >= 225_000) break;
			ReplayWorldEffects.Event event = Recording.at(slot, time);
			if (event == null || time >= event.end) continue;
			ReplayWorldEffects.Place place = event.at(scene, models, plane, time);
			if (place == null || Math.abs(place.x - origin.x - camera.x) > 24
				|| Math.abs(place.y - origin.y - camera.y) > 24) continue;
			attempts++;
			Model base = models.spot(event.id);
			if (base == null) continue;
			Definitions.SpotDef def = models.spotDefinition(event.id);
			if (def == null) continue;
			Animation sequence = ReplayAnimation.load(client, def.animation);
			if (def.animation >= 0 && sequence == null) continue;
			int step = ReplayAnimation.frameAt(sequence, event.frame, time - event.start + event.elapsed);
			ReplayMesh mesh = mesh(event, base, sequence, step, null, 0, def.widthScale, def.heightScale);
			if (mesh == null || mesh.faceCount() > 225_000 - faces) continue;
			// GraphicsObject records absolute elevation. Projectile heights are relative to the ground.
			double height = event.to == null ? place.height : standingHeight(place.x, place.y) + place.height;
			if (!Double.isFinite(height)) continue;
			frame.effects.add(new FloatingFrame.Instance(mesh, place.x, place.y, height,
				place.yaw + def.rotation / 90 * 512, place.pitch));
			faces += mesh.faceCount();
		}
	}

	private FloatingFrame.Instance effect(Recording.Graphic graphic, FloatingFrame.Instance actor, double time)
	{
		Model base = models.spot(graphic.id);
		if (base == null) return null;
		Definitions.SpotDef def = models.spotDefinition(graphic.id);
		if (def == null) return null;
		Animation sequence = ReplayAnimation.load(client, def.animation);
		if (def.animation >= 0 && sequence == null) return null;
		int step = ReplayAnimation.spotFrameAt(sequence, time - graphic.start);
		if (step < 0) return null;
		ReplayMesh mesh = mesh(graphic, base, sequence, step, null, 0, def.widthScale, def.heightScale);
		return mesh == null ? null : new FloatingFrame.Instance(mesh, actor.x, actor.y, actor.height + graphic.height,
			actor.yaw + def.rotation / 90 * 512);
	}

	private void scenery(List<List<Recording.Scenery>> tracks, double time, FloatingFrame frame)
	{
		for (List<Recording.Scenery> track : tracks)
		{
			if (faces > 225_000)
			{
				break;
			}
			Recording.Scenery object = Recording.at(track, time);
			if (object == null || !object.present)
			{
				continue;
			}
			if (displaced(object) ? frame.underBridge.size() < MAX_UNDER_BRIDGE : frame.scenery.size() < MAX_OBJECTS)
			{
				placeObject(object, null, time, frame);
			}
		}
	}

	// Only slot 3 at a bridge is the displaced floor. Kept upper objects use their own heights.
	private boolean displaced(Recording.Scenery object)
	{
		return plane == 0 && object.plane == 3 && scene.terrain.isBridge(object.x, object.y);
	}

	private void placeObject(Recording.Scenery object, ReplayBoat.Placement boat, double time, FloatingFrame frame)
	{
		// An object track has a new entry for each change, including removals and
		// replacements. Only fixed placements in the current neighbourhood are reused.
		FloatingFrame.Instance fixed = boat == null ? placed.get(object) : null;
		if (fixed != null)
		{
			fixed.mesh.textures(this::texture);
			faces += fixed.mesh.faceCount();
			(displaced(object) ? frame.underBridge : frame.scenery).add(fixed);
			return;
		}
		Model base = models.scenery(object);
		if (base == null) return;
		Definitions.ObjectDef def = models.definition(object.id);
		int id = object.animation >= 0 ? object.animation : def == null ? -1 : def.animation;
		Animation animation = ReplayAnimation.load(client, id);
		ReplayMesh mesh = mesh(animation == null ? base : object, base, animation,
			ReplayAnimation.frameAt(animation, 0, time - object.animationStart), null, 0, 128, 128);
		if (mesh == null) return;
		faces += mesh.faceCount();
		double x = object.centreX(def), y = object.centreY(def);
		// The reader groups a bridge's displaced ground with its deck, retaining the original slot.
		boolean underBridge = boat == null && displaced(object);
		int physical = underBridge ? 0 : object.plane + (scene.terrain.isBridge(object.x, object.y) ? 1 : 0);
		double height = boat != null ? boat.elevation(x, y, object.plane)
			: object.plane != plane ? scene.terrain.physicalSurface(x, y, physical) : scene.height(x, y, plane);
		if (!Double.isFinite(height)) return;
		boolean decoration = object.type == 22;
		Terrain.Tile contour = null;
		if (boat == null && decoration && def != null && def.contoured && scene.terrain.isBridge(object.x, object.y))
		{
			contour = scene.terrain.physicalTile(object.x, object.y, physical);
		}
		FloatingFrame.Instance instance = new FloatingFrame.Instance(mesh, boat == null ? x : boat.x(x, y),
			boat == null ? y : boat.y(x, y), height, boat == null ? 0 : boat.yaw, decoration, boat != null, contour);
		if (boat == null && id < 0 && placed.size() < MAX_OBJECTS + MAX_UNDER_BRIDGE) placed.put(object, instance);
		(underBridge ? frame.underBridge : frame.scenery).add(instance);
	}

	private ReplayMesh mesh(Object key, Model base, Animation action, int frame, Animation movement, int step, int width, int height)
	{
		Pose cached = meshes.get(key);
		if (cached != null && cached.base != base)
		{
			// The actor changed equipment or transformed. Don't reuse the old geometry.
			bytes -= meshes.remove(key).mesh.bytes;
			cached = null;
		}
		if (cached == null || !cached.matches(action, frame, movement, step))
		{
			boolean timeLeft = System.nanoTime() < deadline;
			// One very small static model can cover hundreds of tiles. Finish the
			// existing four-copy allowance for these even on a busy arrival tick.
			boolean tile = arrivalPasses > 0 && key == base && action == null && movement == null
				&& base.getVerticesCount() <= 64 && base.getFaceCount() <= 64;
			if (cached == null ? copies > 0 && (timeLeft || firstCopy || tile) : timeLeft)
			{
				if (cached == null)
				{
					copies--;
					firstCopy = false;
				}
				Model model = action == null && movement == null ? base : client.applyTransformations(base, action, frame, movement, step);
				if (model != null)
				{
					// Copy the native scratch model before doing any more animation or texture work.
					ReplayMesh mesh = new ReplayMesh(model, width, height, cached == null ? null : cached.mesh);
					cached = new Pose(base, action, frame, movement, step, mesh);
					remember(key, cached);
				}
			}
			else
			{
				if (cached == null) missingCopies++;
				pending++;
			}
		}
		if (cached == null)
		{
			return null;
		}
		cached.mesh.textures(this::texture);
		return cached.mesh;
	}

	private void remember(Object key, Pose pose)
	{
		Pose old = meshes.put(key, pose);
		bytes += pose.mesh.bytes - (old == null ? 0 : old.mesh.bytes);
		while (bytes > MESH_BUDGET || meshes.size() > 1024)
		{
			// Do not retain an evicted mesh through a cached placement.
			placed.clear();
			bytes -= meshes.remove(meshes.keySet().iterator().next()).mesh.bytes;
		}
	}

	private void texture(int id)
	{
		if (textures.containsKey(id) || textures.size() >= 128 || retry.getOrDefault(id, 0L) > System.nanoTime())
		{
			return;
		}
		TextureProvider provider = client.getTextureProvider();
		if (textureLoads == 0)
		{
			pending++;
			return;
		}
		textureLoads--;
		int[] pixels;
		try
		{
			pixels = provider == null ? null : provider.load(id);
		}
		catch (RuntimeException missing)
		{
			// A recording may refer to a texture the running game revision does not have.
			pixels = null;
		}
		int side = pixels == null ? 0 : (int) Math.sqrt(pixels.length);
		if (side > 0 && side <= 128 && side * side == pixels.length)
		{
			net.runelite.api.Texture[] metadata = provider.getTextures();
			net.runelite.api.Texture texture = metadata != null && id >= 0 && id < metadata.length ? metadata[id] : null;
			textures.put(id, new ReplayMesh.Texture(side, pixels.clone(), texture == null ? 0 : texture.getAnimationDirection(),
				texture == null ? 0 : texture.getAnimationSpeed()));
			retry.remove(id);
		}
		else
		{
			retry.put(id, System.nanoTime() + 1_000_000_000L);
		}
	}

	private static final class Pose
	{
		final Model base;
		final Animation action, movement;
		final int frame, step;
		final ReplayMesh mesh;

		Pose(Model base, Animation action, int frame, Animation movement, int step, ReplayMesh mesh)
		{
			this.base = base;
			this.action = action;
			this.frame = frame;
			this.movement = movement;
			this.step = step;
			this.mesh = mesh;
		}

		boolean matches(Animation action, int frame, Animation movement, int step)
		{
			return this.action == action && this.frame == frame && this.movement == movement && this.step == step;
		}
	}
}
