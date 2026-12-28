package gg.embertide.runelite.viewer;

import static gg.embertide.runelite.RowTypes.*;
import static gg.embertide.runelite.viewer.ReplayJson.*;
import com.google.gson.*;
import gg.embertide.runelite.*;
import java.io.*;
import java.util.*;
import java.util.function.DoubleFunction;
import net.runelite.client.util.Filepath;
import static gg.embertide.runelite.viewer.Recording.*;
import static java.lang.Math.*;

final class RecordingReader {
	// Limit expanded data independently of the compressed file size.
	static final long MAX_BYTES = 128L*1024*1024;
	static final int MAX_LINE = 2*1024*1024;
	static final long MAX_GROUND_VALUES = 40_000_000;
	static final int MAX_SCENE_OBJECTS = 100_000, MAX_OBJECTS = 2_000_000;
	private static final String PLAIN_GROUND = "osrs:ground";
	private int itemChanges, samples, cells, objects, actors, appearances, terrainValues;
	private long groundValues;
	private boolean binaryMotion;
	private int shots, graphics;
	private MotionReader motionReader;
	private final Map<String, ReplayBoat> loaded = new HashMap<>();
	private Set<Actor> crowd = new HashSet<>();
	private int boatRows, boatCorners, boatSamples;
	private long boatCells;

	Recording read(Filepath file) throws IOException {
		reject(!file.isFile() || file.size() > MAX_BYTES, "Choose a recording file smaller than 128 MiB.");
		return read(file.openInputStream(), true);
	}

	Recording read(InputStream source) throws IOException { return read(source, false); }

	private Recording read(InputStream source, boolean local) throws IOException {
		itemChanges = samples = cells = objects = actors = appearances = terrainValues = 0;
		shots = graphics = 0;
		groundValues = 0;
		motionReader = null;
		boatRows = boatCorners = boatSamples = 0;
		boatCells = 0;
		loaded.clear();
		crowd.clear();
		binaryMotion = false;
		var recording = new Recording();
		try (var in = new BufferedInputStream(source);
			var rows = RecordingRows.open(in, 16384)) {
			Scene scene = null;
			double previous = 0;
			DoubleFunction<MotionReader.Sink> replay = t -> sink(last(recording.scenes), t);
			JsonObject row;
			while ((row = rows.next(replay)) != null) {
				recording.rows = rows.count;
				try {
					String type = str(row, "type", "");
					if (scene == null) {
						scene = header(recording, row, type);
						continue;
					}
					double t = number(row, "elapsed_s", previous);
					if (t < previous || t < 0 || t > 10800) {
						throw new IOException("Invalid recording timeline at line " + recording.rows + ".");
					}
					previous = t;
					recording.duration = t;
					var p = obj(row, "payload");
					if (SCENE.equals(type)) {
						reject(recording.scenes.size() >= 128, "Too many scene changes.");
						scene = new Scene(t, str(p, "dimension", scene.dimension));
						loaded.clear();
						crowd.clear();
						recording.scenes.add(scene);
					} else if (MOTION.equals(type)) {
						int extra = motion(scene, t, p);
						// Replay only uses elapsed_s. Reserve the full row id and UTC timestamp
						// when their binary-motion representations are numeric deltas.
						if (binaryMotion && (numeric(row.get("id")) || numeric(row.get("ts")))) extra += 140;
						if (extra > 0) rows.expanded(extra);
					} else if (MICROPHONE.equals(type)) {
						if (local) recording.voice.add(p, t);
					} else if ("osrs.sound".equals(type)) {
						if (local) recording.sounds.add(p, t);
					} else if (HEAD_ICONS.equals(type)) {
						if (local) recording.review.icons(scene, array(p, "icons"), t);
					} else if (HIT.equals(type)) {
						if (local) recording.review.hit(scene, p, t);
					} else if ("player.death".equals(type)) {
						var actor = row.get("user_id");
						if (local && (actor == null || actor.isJsonPrimitive() && "player".equals(actor.getAsString()))) {
							recording.review.death(t, recording.clipAt);
						}
					} else if (REPLAY_SCREEN.contains(type)) {
						if (local) recording.screen.read(type, t, p);
					} else if (!NOT_SHOWN_IN_GAME.contains(type)) {
						parse(recording, scene, type, str(row, "user_id", "player"), t, p);
					}
				} catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException e) {
					throw new IOException("Invalid recording data at line " + recording.rows + ": " + e.getMessage(), e);
				}
			}
			recording.rows = rows.count;
		}
		reject(recording.scenes.isEmpty() || samples == 0, "The recording has no actor positions to replay.");
		recording.sounds.finish();
		recording.review.finish(recording, local);
		int deckFaces = 0;
		for (var scene : recording.scenes) {
			scene.effects.finish();
			for (var track : scene.boats.values()) {
				for (var boat : track) {
					boat.finish();
					deckFaces += boat.floor.triangles.size();
					reject(deckFaces > 100_000, "Too many deck faces.");
				}
			}
			for (var track : scene.objects.values()) {
				track.sort(Comparator.comparingDouble(Scenery::time));
				var first = track.get(0);
				int displayPlane = first.plane == 3 && scene.terrain.isBridge(first.x, first.y) ? 0 : first.plane;

				if (displayPlane != first.plane) scene.terrain.recordedBridgeObject(first.x, first.y);
				long block = Scene.block(first.x >> 3, first.y >> 3, displayPlane);
				scene.nearby.computeIfAbsent(block, key -> new ArrayList<>()).add(track);
				Scenery previous = null;
				for (var object : track) {
					if (previous != null && previous.present && object.present && previous.id == object.id) {
						object.animationStart = previous.animationStart;
					}
					previous = object;
				}
			}

			for (var block : scene.nearby.values()) block.sort(Comparator.comparingInt(track -> -track.get(0).plane));
			for (var actor : scene.actors.values()) actor.lastAnimationSample = null;
		}
		return recording;
	}

	private Scene header(Recording recording, JsonObject row, String type) throws IOException {
		var osrs = obj(row, "osrs");
		if (!HEADER.equals(type) || !MccrSession.GAME.equals(str(row, "game", ""))
			|| !MccrSession.FORMAT.equals(str(row, "format", ""))) {
			throw new IOException("This is not an OSRS Embertide recording (mccr/0.1).");
		}
		recording.revision = integer(osrs, "cache_revision", 0);
		var clip = obj(row, "clip");
		var reason = clip.get("reason");
		recording.review.deathClip = reason != null && reason.isJsonPrimitive() && "death".equals(reason.getAsString());
		var trigger = clip.get("at_s");
		if (numeric(trigger)) recording.clipAt = trigger.getAsDouble();
		String encoding = str(osrs, "motion_xy", "");
		binaryMotion = MccrFileRecorder.BINARY_MOTION.equals(encoding);
		if (binaryMotion || MccrFileRecorder.MOTION_XY.equals(encoding)) motionReader = new MotionReader();
		else if (!encoding.isEmpty()) throw new IOException("Unsupported motion encoding: " + encoding);
		var scene = new Scene(0, str(obj(row, "spatial"), "dimension", "osrs:surface"));
		recording.scenes.add(scene);
		scene.terrain.instance |= bool(osrs, "instance");
		return scene;
	}

	private void drops(List<List<Drop>> slots, JsonObject p, double time) {
		String scope = str(p, "scope", "");
		boolean remove = scope.equals("despawned");
		if (scope.equals("scene")) {
			int x = integer(p, "base_x", -1), y = integer(p, "base_y", -1), size = integer(p, "size", 0);
			if (x < 0 || y < 0 || size <= 0 || size > 256) return;
			for (var track : slots) {
				var d = last(track);
				if (d.end > time && d.x >= x && d.x - x < size && d.y >= y && d.y - y < size) d.end = time;
			}
		} else if (!remove && !scope.equals("baseline") && !scope.equals("spawned")) return;
		for (var e : array(p, "items")) {
			if (itemChanges++ >= 50_000) return;
			if (!e.isJsonArray() || e.getAsJsonArray().size() != 5) continue;
			var a = e.getAsJsonArray();
			int x = u16(a.get(0)), y = u16(a.get(1));
			int plane = unsigned(a.get(2), 3), id = u16(a.get(3));
			int quantity = unsigned(a.get(4), Integer.MAX_VALUE);
			if (x < 0 || y < 0 || plane < 0 || id < 0 || quantity <= 0) continue;
			List<Drop> free = null;
			for (var track : slots) {
				var d = last(track);
				if (!remove && d.end <= time) { free = track; break; }
				if (remove && d.end > time && d.x == x && d.y == y && d.plane == plane && d.id == id && d.quantity == quantity) {
					d.end = time;
					break;
				}
			}
			if (remove) continue;
			if (free == null) {
				if (slots.size() >= 256) continue;
				slots.add(free = new ArrayList<>());
			}
			free.add(new Drop(time, x, y, plane, id, quantity));
		}
	}

	private void parse(Recording r, Scene s, String type, String user, double t, JsonObject p) throws IOException {
		switch (type) {
			case "osrs.environment":
				int sky = unsigned(p.get("sky_color"), 0xffffff);
				if (sky >= 0 && r.sky.size() < 100_000) r.sky.add(new Variant(t, sky));
				break;
			case "osrs.ground_items":
				drops(s.drops, p, t);
				break;
			case REGION:
				s.terrain.instance = bool(p, "instance");
				s.terrain.baseX = integer(p, "base_x", 0);
				s.terrain.baseY = integer(p, "base_y", 0);
				break;
			case GROUND:
				if ((groundValues += (long) array(p, "tiles").size()*GroundRows.SIZE) > MAX_GROUND_VALUES) {
					s.terrain.truncated = true;
				} else {
					GroundRows.read(p, s.terrain);
				}
				break;
			case INSTANCE_HEIGHTS:
				if (integer(p, "base_x", 0) != s.terrain.baseX || integer(p, "base_y", 0) != s.terrain.baseY) {
					throw new IOException("Instance heights do not match the region");
				}
				s.terrain.instanceHeights[plane(integer(p, "plane", 0))] = grid(array(p, "heights"));
				break;
			case PRESENCE:
				actor(s, user).npcId = integer(p, "npc_id", -1);
				// Fall through to read the initial visible NPC variant.
			case "osrs.npc_variant":
				if (present(p, "shown_npc_id")) actor(s, user).variants.add(new Variant(t, integer(p, "shown_npc_id", -1)));
				break;
			case LIFECYCLE:
				actor(s, str(p, "actor_id", user)).presence.add(new Presence(t, !"left".equals(str(p, "state", ""))));
				break;
			case APPEARANCE:
				reject(++appearances > 40_000, "Too many appearance changes.");
				r.appearances.computeIfAbsent(user, ignored -> new ArrayList<>()).add(new Appearance(t,
					ints(array(p, "equipment_ids"), 12), ints(array(p, "colors"), 5), bool(p, "female"), integer(p, "transformed_npc_id", -1)));
				break;
			case POSITION:
				position(s, user, t, p);
				break;
			case POSES:
				Set<Actor> here = new HashSet<>();
				for (var e : array(p, "poses")) {
					var a = e.getAsJsonArray();
					if (a.size() < 11) throw new IllegalArgumentException("Short pose");
					var target = actor(s, a.get(0).getAsString());
					if (!target.id.equals("player") && here.add(target) && !crowd.contains(target)) {
						target.presence.add(new Presence(t, true));
					}
					var sample = new Sample(t, num(a, 1) + .5, num(a, 2) + .5, plane(integer(a, 3)),
						integer(a, 5), integer(a, 6), integer(a, 8), integer(a, 7), integer(a, 10));
					if (a.size() > 12 && !a.get(12).isJsonNull()) sample.slot = integer(a, 12);
					if (!a.get(9).isJsonNull()) {
						graphic(target, sample, integer(a, 9),
							a.size() > 11 && !a.get(11).isJsonNull() ? integer(a, 11) : 0);
					}
					add(target, target.poses, sample);
				}

				for (var previous : crowd) {
					if (!here.contains(previous)) previous.presence.add(new Presence(t, false));
				}
				crowd = here;
				break;
			case "osrs.projectile":
				if (shots < 20_000 && s.effects.projectile(t, p)) shots++;
				break;
			case "osrs.graphics":
				graphics += s.effects.graphics(t, p, 10_000 - graphics);
				break;
			case BOAT:
				boat(s, t, p);
				break;
			case SNAPSHOT:
				for (var e : array(p, "cells")) cell(s, e.getAsJsonArray());
				break;
			case OBJECT:
				String scope = str(p, "scope", "baseline");
				for (var e : array(p, "objects")) object(s, t, scope, e.getAsJsonObject());
				break;
			default:
				break;
		}
	}

	private void boat(Scene scene, double t, JsonObject row) throws IOException {
		String id = str(row, "boat", "");
		if (id.isEmpty() || id.length() > 64 || ++boatRows > 20_000) {
			throw new IOException("Invalid boat identifier or too many boat rows.");
		}
		if (t < .05) t = scene.start;
		var boat = loaded.get(id);
		switch (str(row, "scope", "")) {
			case "gone":
				if (boat != null) {
					boat.until = t;
					loaded.remove(id);
				}
				break;
			case "scene":
				int width = integer(row, "size_x", 0), length = integer(row, "size_y", 0);
				if (width < 1 || width > GroundRows.SIZE || length < 1 || length > GroundRows.SIZE) {
					throw new IOException("Invalid boat dimensions.");
				}
				if (boat == null || width != boat.width || length != boat.length) {
					if (boat != null) boat.until = t;
					if ((boat == null && loaded.size() >= 64) || (boatCorners += (width + 1)*(length + 1)*4) > 2_000_000) {
						throw new IOException("Too many boat scenes.");
					}
					boat = new ReplayBoat(t, width, length);
					loaded.put(id, boat);
					scene.boats.computeIfAbsent(id, ignored -> new ArrayList<>()).add(boat);
				}
				boatLook(boat, t, array(row, "objects"));
				break;
			case "ground":
				if (boat != null) {
					if ((boatCells += array(row, "tiles").size()*(long) boat.length) > 500_000) {
						throw new IOException("Too many boat tiles.");
					}
					GroundRows.readDeck(row, boat, boat.width, boat.length);
				}
				break;
			default:
				break;
		}
	}

	private void boatLook(ReplayBoat boat, double t, JsonArray entries) throws IOException {
		reject(entries.size() > 1024 || (objects += entries.size()) > MAX_OBJECTS, "Too many deck objects.");
		Map<String, Scenery> previous = new HashMap<>();
		if (!boat.looks.isEmpty()) {
			for (var object : last(boat.looks).objects) previous.put(object.key(), object);
		}
		var look = new ReplayBoat.Look(t);
		for (var entry : entries) {
			var j = entry.getAsJsonObject();
			var object = scenery(j, t, true);
			if (object.id < 0 || object.x < 0 || object.x >= boat.width || object.y < 0 || object.y >= boat.length) continue;
			var old = previous.get(object.key());

			look.add(old != null && old.animation == object.animation ? old : object);
		}
		boat.looks.add(look);
	}

	private void boatPose(double t, JsonArray a) throws IOException {
		if (a.size() < 6) return;
		var boat = loaded.get(a.get(0).getAsString());
		if (boat == null) return;
		double x = num(a, 1), y = num(a, 2), dx = num(a, 4), dy = num(a, 5);
		if (abs(x) > 100_000 || abs(y) > 100_000 || hypot(dx, dy) < .5) return;
		reject(++boatSamples > 1_000_000, "Too many boat motion samples.");
		boat.poses.add(new ReplayBoat.Pose(t, x, y, plane(integer(a, 3)), atan2(dy, dx)));
	}

	private void position(Scene s, String user, double t, JsonObject p) throws IOException {
		var o = obj(p, "osrs");
		if (!o.has("world_x") || !o.has("world_y")) return;
		var actor = actor(s, user);
		var sample = new Sample(t, number(o, "world_x", 0) + .5, number(o, "world_y", 0) + .5,
			plane(integer(p, "plane", 0)), integer(o, "orientation", 0), integer(o, "animation", -1),
			integer(o, "animation_frame", -1), integer(o, "pose_animation", -1), integer(o, "npc_id", actor.npcId));
		graphic(actor, sample, integer(o, "graphic", -1), integer(o, "graphic_height", 0));
		add(actor, actor.poses, sample);
	}

	private static void graphic(Actor actor, Sample sample, int id, int height) {
		if (id < 0 || id > 65535) return;

		var previous = last(actor.poses);
		var old = continuous(actor, previous, sample) ? previous.graphic : null;
		if (old == null || old.id != id) sample.graphic = new Graphic(id, height, sample.t);
		else sample.graphic = old.height == height ? old : new Graphic(id, height, old.start);
	}

	private static boolean continuous(Actor actor, Sample previous, Sample sample) {
		var state = last(actor.presence);
		return previous != null && previous.plane == sample.plane && sample.t - previous.t < 2
			&& (state == null || previous.t >= state.t);
	}

	private static <T> T last(List<T> list) { return list.isEmpty() ? null : list.get(list.size() - 1); }

	private MotionReader.Sink sink(Scene scene, double t) {
		return (id, x, y, level, orientation, animation, frame, pose) -> {
			var moving = actor(scene, id);
			add(moving, moving.motion, new Sample(t, x, y, plane(level), orientation, animation, frame, pose, -1));
		};
	}

	private int motion(Scene scene, double t, JsonObject payload) throws IOException {
		int extra = 0;
		var values = payload.get("samples");
		if (binaryMotion && values != null && !values.isJsonArray()) {
			extra = motionReader.decode(values, sink(scene, t));
		} else {
			for (var element : array(payload, "samples")) {
				var a = element.getAsJsonArray();
				if (a.size() < 8) throw new IllegalArgumentException("Short motion sample");
				var id = a.get(0).getAsString();
				var moving = actor(scene, id);
				double x = num(a, 1), y = num(a, 2);
				if (motionReader != null) {
					long[] next = motionReader.coordinates(id, x, y);
					x = next[0]/1000.0;
					y = next[1]/1000.0;
				}
				add(moving, moving.motion, new Sample(t, x, y, plane(integer(a, 3)),
					integer(a, 4), integer(a, 5), integer(a, 6), integer(a, 7), -1));
			}
		}
		for (var e : array(payload, "boats")) boatPose(t, e.getAsJsonArray());
		return extra;
	}

	private void cell(Scene s, JsonArray a) throws IOException {
		if (a.size() < 4) throw new IllegalArgumentException("Short ground cell");
		var material = a.get(3).getAsString();
		boolean plain = PLAIN_GROUND.equals(material);
		if (!plain && !material.startsWith(SceneMapper.UNDERLAY) && !material.startsWith(SceneMapper.OVERLAY)) return;
		if (!plain) {
			int materialId = Integer.parseInt(material.substring(material.lastIndexOf(':') + 1));
			reject(materialId < 0 || materialId > 65535, "Invalid ground material ID");
		}
		reject(++cells > 100_000, "Too many ground cells.");
		int x = integer(a, 0), y = -integer(a, 2), h = integer(a, 1), plane = plane(floorDiv(h, SceneMapper.PLANE_HEIGHT));
		s.ground.put(groundKey(x, y, plane), new Ground(x, y, plane, (h - plane*SceneMapper.PLANE_HEIGHT)*(double) SceneMapper.LOCAL_TILE_SIZE, material));
	}

	private void object(Scene s, double t, String scope, JsonObject j) throws IOException {
		reject(++s.objectEntries > MAX_SCENE_OBJECTS || ++objects > MAX_OBJECTS, "Too many scene objects.");
		boolean baseline = "baseline".equals(scope);
		var object = scenery(j, baseline ? s.start : t, !"despawned".equals(scope));
		var track = s.objects.computeIfAbsent(object.key(integer(j, "id", object.id)), ignored -> new ArrayList<>());
		if (baseline && !track.isEmpty()) {
			var previous = last(track);
			if (previous.present && previous.id == object.id) return;
			object = scenery(j, t, true);
		}
		track.add(object);
	}

	private Scenery scenery(JsonObject j, double t, boolean present) {
		var object = new Scenery(t,
			integer(j, "anchor_x", integer(j, "x", 0)), integer(j, "anchor_y", integer(j, "y", 0)),
			plane(integer(j, "plane", 0)), integer(j, "impostor_id", integer(j, "id", -1)),
			integer(j, "type", 10), integer(j, "orientation", 0) & 3, integer(j, "kind", 0), present);
		int animation = integer(j, "animation", -1);
		if (animation >= 0 && animation <= 65535) object.animation = animation;
		return object;
	}

	private Actor actor(Scene scene, String id) throws IOException {
		reject(id.length() > 256, "Actor identifier is too long.");
		var a = scene.actors.get(id);
		if (a == null) {
			reject(++actors > 16_384, "Too many actors.");
			a = new Actor(id);
			scene.actors.put(id, a);
		}
		return a;
	}

	private int[][] grid(JsonArray array) throws IOException {
		final int size = GroundRows.SIZE + 1;
		reject(array.size() != size, "Invalid terrain grid width");
		var result = new int[size][];
		for (int x = 0; x < size; x++) {
			result[x] = ints(array.get(x).getAsJsonArray(), size);
			reject(result[x].length != size, "Invalid terrain grid height");
			for (int value : result[x]) {
				reject(value < -32768 || value > 32768, "Invalid terrain grid value");
			}
			reject((terrainValues += size) > 2_000_000, "Terrain grid budget exceeded");
		}
		return result;
	}

	private void add(Actor actor, List<Sample> track, Sample sample) throws IOException {
		reject(++samples > 1_000_000, "Too many motion samples.");
		reject(abs(sample.x) > 100_000 || abs(sample.y) > 100_000, "Invalid actor coordinates.");
		var previous = actor.lastAnimationSample;
		if (continuous(actor, previous, sample)) {
			if (previous.pose == sample.pose) sample.poseStart = previous.poseStart;
			if (previous.animation == sample.animation && previous.frame == sample.frame) sample.frameStart = previous.frameStart;
		}
		actor.lastAnimationSample = sample;
		track.add(sample);
	}

	static final class LimitedInput extends FilterInputStream {
		private long count;

		LimitedInput(InputStream in) { super(in); }

		@Override
		public int read() throws IOException {
			int value = in.read();
			if (value >= 0) counted(1);
			return value;
		}

		@Override
		public int read(byte[] bytes, int offset, int length) throws IOException {
			int amount = in.read(bytes, offset, length);
			if (amount > 0) counted(amount);
			return amount;
		}

		void counted(int amount) throws IOException {
			reject((count += amount) > MAX_BYTES, "Decompressed recording exceeds 128 MiB.");
		}
	}

	static final class Lines {
		private final BufferedReader input;
		private final char[] chars;
		private int offset, end;

		Lines(BufferedReader input) { this(input, 16384); }

		Lines(BufferedReader input, int size) {
			this.input = input;
			chars = new char[size];
		}

		String next() throws IOException { return next(MAX_LINE); }

		String next(int limit) throws IOException {
			StringBuilder tail = null;
			while (true) {
				if (offset >= end) {
					end = input.read(chars, 0, chars.length);
					offset = 0;
					if (end < 0) return tail == null ? null : tail.toString();
				}
				int from = offset;
				while (offset < end && chars[offset] != '\n') offset++;
				int count = offset - from;
				if ((tail == null ? 0 : tail.length()) + count > limit) {
					throw new IOException(limit == MAX_LINE ? "A recording line exceeds 2 MiB." : "Large header");
				}
				if (offset < end) {
					offset++;
					return tail == null ? new String(chars, from, count) : tail.append(chars, from, count).toString();
				}
				if (tail == null) tail = new StringBuilder(count);
				tail.append(chars, from, count);
			}
		}
	}

	static void depth(String line) {
		int depth = 0;
		boolean string = false;
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (string) {
				if (c == '\\') i++; // Skip the escaped character.
				else if (c == '"') string = false;
			} else if (c == '"') {
				string = true;
			} else if ((c == '{' || c == '[') && ++depth > 32) {
				throw new IllegalArgumentException("JSON nesting exceeds 32");
			} else if (c == '}' || c == ']') {
				depth--;
			}
		}
	}

	private static void reject(boolean invalid, String reason) throws IOException {
		if (invalid) throw new IOException(reason);
	}

	private static int plane(int value) {
		if (value < 0 || value > 3) throw new IllegalArgumentException("Invalid plane");
		return value;
	}

	private static int[] ints(JsonArray a, int max) {
		if (a.size() > max) throw new IllegalArgumentException("Appearance array is too long");
		var out = new int[a.size()];
		for (int i = 0; i < out.length; i++) out[i] = integer(a, i);
		return out;
	}

	private static int integer(JsonArray a, int i) { return (int) num(a, i); }
	private static double num(JsonArray a, int i) { return finite(a.get(i).getAsDouble()); }

	private static double finite(double d) {
		if (!Double.isFinite(d)) throw new IllegalArgumentException("Non-finite number");
		return d;
	}

	private static boolean present(JsonObject o, String key) { return o.has(key) && !o.get(key).isJsonNull(); }
	private static double number(JsonObject o, String key, double fallback) { return present(o, key) ? finite(o.get(key).getAsDouble()) : fallback; }
	private static int integer(JsonObject o, String key, int fallback) { return (int) number(o, key, fallback); }
	private static boolean bool(JsonObject o, String key) { return present(o, key) && o.get(key).getAsBoolean(); }
	private static String str(JsonObject o, String key, String fallback) { return present(o, key) ? o.get(key).getAsString() : fallback; }
	private static JsonObject obj(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : new JsonObject(); }
	private static JsonArray array(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray(); }
}
