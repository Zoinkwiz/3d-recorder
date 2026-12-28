package gg.embertide.runelite.viewer;

import java.util.*;
import java.util.List;
import net.runelite.api.*;
import static java.lang.Math.*;

final class FloatingScene {
	private static final String NO_GROUND = "No ground in this recording, so only figures and objects are shown.";
	private static final String PARTIAL_GROUND = "This recording saved the floor only near where you walked.";
	private static final int MAX_ACTORS = 48, MAX_OBJECTS = 768, MAX_UNDER_BRIDGE = 1024;
	private static final long MESH_BUDGET = 24L*1024*1024;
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
	private int warmed, arrivalPasses;
	private final List<List<Recording.Scenery>> warmUpper = new ArrayList<>();
	private int blockX, blockY, plane = -1;
	private long bytes, deadline;
	private int pending, copies, missingCopies, faces, cursor, textureLoads;
	private boolean firstCopy;
	private double brightness = ReplayRaster.DEFAULT_BRIGHTNESS;
	private String status = "";

	FloatingScene(Client client) {
		this.client = client;
		models = new CacheModels(client);
	}

	String status() { return status; }
	boolean pending() { return pending > 0; }

	FloatingFrame capture(Recording recording, double time, ReplayCamera camera) {
		var now = recording.sceneAt(time);
		var origin = now.origin(time);
		if (now != scene) {
			scene = now;
			current = layers(now, recording.revision);
			plane = -1;
		}
		pending = faces = missingCopies = 0;
		if (origin == null) {
			status = "No actors at this point. Try another moment.";
			return null;
		}
		models.snapshotGround(scene);

		beginGroup(5);
		textureLoads = 3;
		deadline = System.nanoTime() + CAPTURE_NANOS;
		int bx = (int) floor((origin.x + camera.x)/ReplayFloor.SIZE);
		int by = (int) floor((origin.y + camera.y)/ReplayFloor.SIZE);
		boolean expand = camera.distance >= 3300 || camera.pitch < 220;
		boolean moved = bx != blockX || by != blockY || origin.plane != plane || wide != expand;
		if (moved) {
			placed.clear();
			if (plane != origin.plane || abs(bx - blockX) > 1 || abs(by - blockY) > 1) arrivalPasses = 8;
			wide = expand;
			paving.clear();
			rim.clear();
			blockX = bx;
			blockY = by;
			plane = origin.plane;
			nearby.clear();
			distant.clear();
		}

		var provider = client.getTextureProvider();
		if (provider != null && provider.getBrightness() != brightness) {
			brightness = provider.getBrightness();
			textures.clear();
		}

		Map<Integer, ReplayMesh.Texture> table = new HashMap<>();
		placeBoats(origin, time);
		FloatingFrame frame = new FloatingFrame(origin.x, origin.y, standingHeight(origin.x, origin.y), camera, table, brightness);
		actors(recording, time, origin, camera, frame);
		worldEffects(time, origin, camera, frame);
		if (models.deferred()) pending++;
		if (!boats.isEmpty()) {
			beginGroup(4);
			for (var boat : boats) {
				frame.decks.add(boat);
				boat.floor().textures.forEach(this::texture);
				for (var object : boat.look.objects) {
					if (frame.objectCount() >= MAX_OBJECTS || faces > 225_000) break;
					placeObject(object, boat, time, frame);
				}
			}
			if (models.deferred()) pending++;
		}
		for (var block : BLOCKS) {
			if (wide || block.visible(scene.terrain, bx, by, plane)) patch(frame, bx + block.dx, by + block.dy, moved, block.ring);
		}
		beginGroup(4);

		int before = missingCopies;
		scenery(paving, time, frame);
		if (before == missingCopies && !models.deferred()) arrivalPasses = 0;
		if (arrivalPasses > 0) {
			arrivalPasses--;
			frame.loadingGround = true;
		}
		scenery(rim, time, frame);
		scenery(nearby, time, frame);
		drops(time, origin, camera, frame);
		scenery(distant, time, frame);
		if (models.deferred()) pending++;
		frame.sky = recording.skyAt(time);
		int cycle = (int) floor(time*50 + 1e-7);
		textures.forEach((id, texture) -> table.put(id, texture.at(cycle)));
		status = frame.actors.size() + (frame.actors.size() == 1 ? " actor · " : " actors · ")
			+ frame.objectCount() + (frame.objectCount() == 1 ? " object" : " objects")
			+ (pending > 0 ? " · Loading nearby models" : "")
			+ (!scene.terrain.recorded() ? "\n" + NO_GROUND : scene.terrain.sampled ? "\n" + PARTIAL_GROUND : "")
			+ (scene.terrain.truncated ? "\nPart of the ground was too large to load." : "")
			+ (models.lastProblem().isEmpty() ? "" : "\n" + models.lastProblem());
		return frame;
	}

	private void drops(double time, Recording.Sample origin, ReplayCamera camera, FloatingFrame frame) {
		int attempts = 0;
		for (var track : scene.drops) {
			if (attempts >= 12 || faces >= 225_000) break;
			var item = Recording.at(track, time);
			if (item == null || item.end <= time || item.plane != plane) continue;
			double x = item.x + .5, y = item.y + .5;
			if (abs(x - origin.x - camera.x) > 16 || abs(y - origin.y - camera.y) > 16) continue;
			attempts++;
			Model base = models.drop(item);
			if (base == null) continue;
			ReplayMesh mesh = mesh(base, base, null, 0, null, 0, 128, 128);
			if (mesh == null || faces + mesh.faceCount() > 225_000) continue;
			frame.drops.add(new FloatingFrame.Instance(mesh, x, y, standingHeight(x, y), 0));
			faces += mesh.faceCount();
		}
	}

	private void beginGroup(int limit) {
		models.beginTick(limit);
		copies = limit;
		firstCopy = true;
	}

	private static final class FloorKey {
		final Terrain terrain;
		final long block;

		FloorKey(Terrain terrain, long block) { this.terrain = terrain; this.block = block; }
		@Override public int hashCode() { return 31*System.identityHashCode(terrain) + Long.hashCode(block); }
		@Override public boolean equals(Object other) {
			return other instanceof FloorKey && terrain == ((FloorKey) other).terrain && block == ((FloorKey) other).block;
		}
	}

	private static final class Layers {
		final Recording.Scene scene;
		final BridgeScenery bridge;
		final KeptScenery kept;

		Layers(Client client, Recording.Scene scene, int revision) {
			this.scene = scene;
			bridge = new BridgeScenery(client, scene, revision);
			kept = new KeptScenery(client, scene, revision);
		}
	}

	private Layers layers(Recording.Scene target, int revision) {
		var result = layers.get(target);
		if (result == null) {
			if (layers.size() == 2) layers.remove(layers.keySet().iterator().next());
			layers.put(target, result = new Layers(client, target, revision));
		}
		return result;
	}

	private void patch(FloatingFrame frame, int x, int y, boolean moved, int ring) {
		if (moved) {
			var tracks = current.bridge.tracks(x, y, plane);
			if (tracks != null) {
				int decorations = 0;

				if (ring < 2 && scene.terrain.instance) {
					for (var track : tracks) if (track.get(0).type == 22) decorations++;
				}
				for (var track : tracks) {
					if (displaced(track.get(0))) (ring < 2 ? paving : rim).add(track);
					else if (decorations >= 32 && track.get(0).type == 22) paving.add(track);
					else if (ring < 2) nearby.add(track);
					else if (ring == 2 || wide) distant.add(track);
				}
			}
			if (ring <= 2 || wide) current.kept.append(x, y, plane, ring < 2 ? nearby : distant);
		}
		if (!scene.terrain.recorded()) return;
		var key = new FloorKey(scene.terrain, Recording.Scene.block(x, y, plane));
		var patch = floor.get(key);
		if (patch == null) {
			int tx = x*ReplayFloor.SIZE, ty = y*ReplayFloor.SIZE;
			patch = ring == 0 ? new ReplayFloor(scene.terrain, tx, ty, plane)
				: ReplayFloor.deferred(scene.terrain, tx, ty, plane);
			if (floor.size() >= 64) floor.remove(floor.keySet().iterator().next());
			floor.put(key, patch);
		}
		patch.textures.forEach(this::texture);
		frame.floor.add(patch);
	}

	private static final class Block {
		final int dx, dy, ring;

		Block(int dx, int dy) {
			this.dx = dx;
			this.dy = dy;
			ring = max(abs(dx), abs(dy));
		}

		boolean visible(Terrain terrain, int bx, int by, int plane) {
			return ring <= 2 || plane == 0 && terrain.hasBridgeInPatch(
				(bx + dx)*ReplayFloor.SIZE, (by + dy)*ReplayFloor.SIZE);
		}
	}

	private static List<Block> centreFirst() {
		List<Block> blocks = new ArrayList<>();
		for (int x = -3; x <= 3; x++) {
			for (int y = -3; y <= 3; y++) blocks.add(new Block(x, y));
		}
		blocks.sort(Comparator.comparingInt(b -> b.ring));
		return blocks;
	}

	static Recording.Sample nextJump(Recording.Scene scene, double time) {
		var player = scene.actors.get("player");
		if (player == null) return null;
		int at = Recording.floor(player.poses, time);
		if (at < 0) return null;
		var here = player.poses.get(at);
		for (int i = at + 1; i < player.poses.size() && i <= at + 8; i++) {
			var next = player.poses.get(i);
			if (next.t > time + 2) break;
			if (next.plane != here.plane || abs(next.x - here.x) >= 24 || abs(next.y - here.y) >= 24) return next;
		}
		return null;
	}

	void prewarm(Recording recording, double time, long tickStart) { prewarm(recording, time, tickStart, true); }

	void prewarm(Recording recording, double time, long tickStart, boolean playing) {
		long now = System.nanoTime();
		if (now - tickStart >= CAPTURE_NANOS || scene == null) return;
		var target = recording.sceneAt(time);
		Recording.Sample next = playing ? nextJump(target, time) : null;
		if (playing && recording.scenes.size() > 1) {
			int at = recording.scenes.indexOf(target) + 1;
			if (at < recording.scenes.size()) {
				var following = recording.scenes.get(at);
				if (following.start <= time + 2 && (next == null || following.start <= next.t)) {
					var arrival = following.origin(following.start);
					if (arrival != null) {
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
		int bx = next == null ? blockX : (int) floor(next.x/ReplayFloor.SIZE);
		int by = next == null ? blockY : (int) floor(next.y/ReplayFloor.SIZE);
		if (warming == null || warming.scene != target || bx != warmX || by != warmY || level != warmPlane) {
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
		long until = min(now + 1_500_000L, tickStart + CAPTURE_NANOS);

		if (crowd != null && !warmBridge && warmBlock >= 1 && next != null && next.t > time) warmActor(recording, next, until);
		if (warmBlock == BLOCKS.size() || System.nanoTime() >= until) return;
		int remaining = 4;
		models.beginTick(remaining);
		for (int i = 0; i < 384 && warmBlock < BLOCKS.size() && remaining > 0 && System.nanoTime() < until; i++) {
			var block = BLOCKS.get(warmBlock);
			int x = bx + block.dx, y = by + block.dy;
			boolean visit = warmBridge ? target.terrain.hasBridgeInPatch(x*ReplayFloor.SIZE, y*ReplayFloor.SIZE)
				: block.ring <= 2;
			List<List<Recording.Scenery>> tracks = visit ? warming.bridge.tracks(x, y, level) : null;
			int count = tracks == null ? 0 : tracks.size();
			if (!warmBridge && visit && warmTrack == count && warmUpper.isEmpty()) warming.kept.append(x, y, level, warmUpper);
			if (warmTrack >= count + warmUpper.size()) {
				warmBlock++;
				warmTrack = 0;
				warmUpper.clear();
				if (warmBridge && warmBlock == BLOCKS.size()) {
					warmBridge = false;
					warmBlock = 0;
				}
				continue;
			}
			List<Recording.Scenery> track = warmTrack < count ? tracks.get(warmTrack) : warmUpper.get(warmTrack - count);
			Recording.Scenery object = Recording.at(track, next == null ? time : next.t);
			if (object != null && object.present && (level == 0 && object.plane == 3) == warmBridge) {
				Model base = models.scenery(object);
				if (models.deferred() || System.nanoTime() >= until) break;
				if (base != null && object.animation < 0 && !meshes.containsKey(base)) {
					var def = models.definition(object.id);
					if (System.nanoTime() >= until) break;
					if (def != null && def.animation < 0) {
						remember(base, new Pose(base, null, 0, null, 0, new ReplayMesh(base, 128, 128)));
						remaining--;
					}
				}
			}
			warmTrack++;
		}
	}

	private void warmActor(Recording recording, Recording.Sample next, long until) {
		for (int i = 0; i < 32 && warmed < 12 && crowd.hasNext() && System.nanoTime() < until; i++) {
			var actor = crowd.next();
			if ("player".equals(actor.id) || meshes.containsKey(actor)) continue;
			var sample = actor.sample(next.t);
			if (sample == null || sample.plane != next.plane || abs(sample.x - next.x) > 16
				|| abs(sample.y - next.y) > 16) continue;
			var look = recording.appearance(actor.id, next.t);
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

	private void placeBoats(Recording.Sample origin, double time) {
		boats.clear();
		for (var track : scene.boats.values()) {
			ReplayBoat boat = Recording.at(track, time);
			ReplayBoat.Pose pose = boat == null ? null : boat.pose(time);
			if (pose == null || pose.plane != plane || abs(pose.x - origin.x) > 32 || abs(pose.y - origin.y) > 32) continue;
			var look = Recording.at(boat.looks, time);
			if (look != null) boats.add(boat.new Placement(look, pose, scene.height(pose.x, pose.y, pose.plane)));
		}
		boats.sort(Comparator.comparingDouble(boat -> hypot(boat.pose.x - origin.x, boat.pose.y - origin.y)));
	}

	private double standingHeight(double x, double y) {
		for (var boat : boats) {
			double deck = boat.deckHeight(x, y);
			if (Double.isFinite(deck)) return deck;
		}
		return scene.height(x, y, plane);
	}

	private ReplayMesh actorMesh(Recording.Actor actor, Recording.Sample sample, Recording.Appearance look, int npc, double time) {
		Animation action = ReplayAnimation.load(client, sample.animation);
		Model base = models.actor(look, npc, action);
		if (base == null) return null;
		Animation pose = ReplayAnimation.load(client, sample.pose);
		return mesh(actor, base, action, ReplayAnimation.frameAt(action, sample.frame, time - sample.frameStart),
			pose, ReplayAnimation.frameAt(pose, 0, time - sample.poseStart),
			npc < 0 ? 128 : models.npcWidth(npc), npc < 0 ? 128 : models.npcHeight(npc));
	}

	private void actors(Recording recording, double time, Recording.Sample origin, ReplayCamera camera, FloatingFrame frame) {
		var visible = ReplayActors.visible(recording, scene, origin, time, camera, models);
		int count = min(MAX_ACTORS, visible.size());

		for (int i = 0; i < count; i++) {
			var at = visible.get(i == 0 ? 0 : 1 + (cursor + i - 1) % (count - 1));
			var sample = at.sample;
			ReplayMesh mesh = actorMesh(at.actor, sample, at.appearance, at.npc, time);
			if (mesh != null) {
				at.instance = new FloatingFrame.Instance(mesh, sample.x, sample.y,
					standingHeight(sample.x, sample.y), sample.orientation);

				if (sample.graphic != null) at.effect = effect(sample.graphic, at.instance, time);
			}
		}

		for (int i = 0; i < count && faces < 100_000; i++) {
			var at = visible.get(i);
			if (at.instance != null) {
				frame.actors.add(at.instance);
				ReplayHit.collect(frame.hits, scene.hits.get(at.actor.id), at, time);
				faces += at.instance.mesh.faceCount();
				if (at.effect != null) {
					frame.effects.add(at.effect);
					faces += at.effect.mesh.faceCount();
				}
			}
		}
		cursor = count <= 1 ? 0 : (cursor + 1) % (count - 1);
	}

	private void worldEffects(double time, Recording.Sample origin, ReplayCamera camera, FloatingFrame frame) {
		// Shots cannot spend the budget for floor hazards. Both still share the face limit.
		int shots = 0, stationary = 0;
		for (var slot : scene.effects.slots) {
			if (faces >= 225_000) break;
			var event = Recording.at(slot, time);
			if (event == null || time >= event.end) continue;
			if ((event.to == null ? stationary : shots) >= ReplayWorldEffects.MAX_ATTEMPTS) continue;
			var place = event.at(scene, models, plane, time);
			if (place == null || abs(place.x - origin.x - camera.x) > 24
				|| abs(place.y - origin.y - camera.y) > 24) continue;
			if (event.to == null) stationary++; else shots++;
			Model base = models.spot(event.id);
			if (base == null) continue;
			var def = models.spotDefinition(event.id);
			if (def == null) continue;
			Animation sequence = ReplayAnimation.load(client, def.animation);
			if (def.animation >= 0 && sequence == null) continue;
			int step = ReplayAnimation.frameAt(sequence, event.frame, time - event.start + event.elapsed);
			ReplayMesh mesh = mesh(event, base, sequence, step, null, 0, def.widthScale, def.heightScale);
			if (mesh == null || mesh.faceCount() > 225_000 - faces) continue;

			double height = event.to == null ? place.height : standingHeight(place.x, place.y) + place.height;
			if (!Double.isFinite(height)) continue;
			frame.effects.add(new FloatingFrame.Instance(mesh, place.x, place.y, height,
				place.yaw + def.rotation/90*512, place.pitch));
			faces += mesh.faceCount();
		}
	}

	private FloatingFrame.Instance effect(Recording.Graphic graphic, FloatingFrame.Instance actor, double time) {
		Model base = models.spot(graphic.id);
		if (base == null) return null;
		var def = models.spotDefinition(graphic.id);
		if (def == null) return null;
		Animation sequence = ReplayAnimation.load(client, def.animation);
		if (def.animation >= 0 && sequence == null) return null;
		int step = ReplayAnimation.spotFrameAt(sequence, time - graphic.start);
		if (step < 0) return null;
		ReplayMesh mesh = mesh(graphic, base, sequence, step, null, 0, def.widthScale, def.heightScale);
		return mesh == null ? null : new FloatingFrame.Instance(mesh, actor.x, actor.y, actor.height + graphic.height,
			actor.yaw + def.rotation/90*512);
	}

	private void scenery(List<List<Recording.Scenery>> tracks, double time, FloatingFrame frame) {
		for (var track : tracks) {
			if (faces > 225_000) break;
			var object = Recording.at(track, time);
			if (object == null || !object.present) continue;
			if (displaced(object) ? frame.underBridge.size() < MAX_UNDER_BRIDGE : frame.scenery.size() < MAX_OBJECTS) {
				placeObject(object, null, time, frame);
			}
		}
	}

	private boolean displaced(Recording.Scenery object) {
		return plane == 0 && object.plane == 3 && scene.terrain.isBridge(object.x, object.y);
	}

	private void placeObject(Recording.Scenery object, ReplayBoat.Placement boat, double time, FloatingFrame frame) {
		FloatingFrame.Instance fixed = boat == null ? placed.get(object) : null;
		if (fixed != null) {
			fixed.mesh.textures(this::texture);
			faces += fixed.mesh.faceCount();
			(displaced(object) ? frame.underBridge : frame.scenery).add(fixed);
			return;
		}
		Model base = models.scenery(object);
		if (base == null) return;
		var def = models.definition(object.id);
		int id = object.animation >= 0 ? object.animation : def == null ? -1 : def.animation;
		Animation animation = ReplayAnimation.load(client, id);
		ReplayMesh mesh = mesh(animation == null ? base : object, base, animation,
			ReplayAnimation.frameAt(animation, 0, time - object.animationStart), null, 0, 128, 128);
		if (mesh == null) return;
		faces += mesh.faceCount();
		double x = object.centreX(def), y = object.centreY(def);
		boolean underBridge = boat == null && displaced(object);
		int physical = underBridge ? 0 : object.plane + (scene.terrain.isBridge(object.x, object.y) ? 1 : 0);
		double height = boat != null ? boat.elevation(x, y, object.plane)
			: object.plane != plane ? scene.terrain.physicalSurface(x, y, physical) : scene.height(x, y, plane);
		if (!Double.isFinite(height)) return;
		boolean decoration = object.type == 22;
		Terrain.Tile contour = null;
		if (boat == null && decoration && def != null && def.contoured && scene.terrain.isBridge(object.x, object.y)) {
			contour = scene.terrain.physicalTile(object.x, object.y, physical);
		}
		var instance = new FloatingFrame.Instance(mesh, boat == null ? x : boat.x(x, y),
			boat == null ? y : boat.y(x, y), height, boat == null ? 0 : boat.yaw, decoration, boat != null, contour);
		if (boat == null && id < 0 && placed.size() < MAX_OBJECTS + MAX_UNDER_BRIDGE) placed.put(object, instance);
		(underBridge ? frame.underBridge : frame.scenery).add(instance);
	}

	private ReplayMesh mesh(Object key, Model base, Animation action, int frame, Animation movement, int step, int width, int height) {
		var cached = meshes.get(key);
		if (cached != null && cached.base != base) {
			bytes -= meshes.remove(key).mesh.bytes;
			cached = null;
		}
		if (cached == null || !cached.matches(action, frame, movement, step)) {
			boolean timeLeft = System.nanoTime() < deadline;
			boolean tile = arrivalPasses > 0 && key == base && action == null && movement == null
				&& base.getVerticesCount() <= 64 && base.getFaceCount() <= 64;
			if (cached == null ? copies > 0 && (timeLeft || firstCopy || tile) : timeLeft) {
				if (cached == null) {
					copies--;
					firstCopy = false;
				}
				Model model = action == null && movement == null ? base : client.applyTransformations(base, action, frame, movement, step);
				if (model != null) {
					var mesh = new ReplayMesh(model, width, height, cached == null ? null : cached.mesh);
					cached = new Pose(base, action, frame, movement, step, mesh);
					remember(key, cached);
				}
			} else {
				if (cached == null) missingCopies++;
				pending++;
			}
		}
		if (cached == null) return null;
		cached.mesh.textures(this::texture);
		return cached.mesh;
	}

	private void remember(Object key, Pose pose) {
		Pose old = meshes.put(key, pose);
		bytes += pose.mesh.bytes - (old == null ? 0 : old.mesh.bytes);
		while (bytes > MESH_BUDGET || meshes.size() > 1024) {
			placed.clear();
			bytes -= meshes.remove(meshes.keySet().iterator().next()).mesh.bytes;
		}
	}

	private void texture(int id) {
		if (textures.containsKey(id) || textures.size() >= 128 || retry.getOrDefault(id, 0L) > System.nanoTime()) return;
		var provider = client.getTextureProvider();
		if (textureLoads == 0) {
			pending++;
			return;
		}
		textureLoads--;
		int[] pixels;
		try {
			pixels = provider == null ? null : provider.load(id);
		} catch (RuntimeException missing) {
			pixels = null;
		}
		int side = pixels == null ? 0 : (int) sqrt(pixels.length);
		if (side > 0 && side <= 128 && side*side == pixels.length) {
			net.runelite.api.Texture[] metadata = provider.getTextures();
			net.runelite.api.Texture texture = metadata != null && id >= 0 && id < metadata.length ? metadata[id] : null;
			textures.put(id, new ReplayMesh.Texture(side, pixels.clone(), texture == null ? 0 : texture.getAnimationDirection(),
				texture == null ? 0 : texture.getAnimationSpeed()));
			retry.remove(id);
		} else {
			retry.put(id, System.nanoTime() + 1_000_000_000L);
		}
	}

	private static final class Pose {
		final Model base;
		final Animation action, movement;
		final int frame, step;
		final ReplayMesh mesh;

		Pose(Model base, Animation action, int frame, Animation movement, int step, ReplayMesh mesh) {
			this.base = base;
			this.action = action;
			this.frame = frame;
			this.movement = movement;
			this.step = step;
			this.mesh = mesh;
		}

		boolean matches(Animation action, int frame, Animation movement, int step) {
			return this.action == action && this.frame == frame && this.movement == movement && this.step == step;
		}
	}
}
