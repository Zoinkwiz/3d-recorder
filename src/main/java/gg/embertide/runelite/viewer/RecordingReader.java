package gg.embertide.runelite.viewer;

import com.google.gson.*;
import gg.embertide.runelite.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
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
	private boolean deltaMotion;
	private int shots, graphics;
	private final Map<String, long[]> motionCoordinates = new HashMap<>();
	private final Map<String, ReplayBoat> loaded = new HashMap<>();
	private final Set<Actor> crowd = new HashSet<>();
	private int boatRows, boatCorners, boatSamples;
	private long boatCells;

	Recording read(Filepath file) throws IOException {
		if (!file.isFile() || file.size() > MAX_BYTES) throw new IOException("Choose a recording file smaller than 128 MiB.");
		return read(file.openInputStream(), true);
	}

	Recording read(InputStream source) throws IOException { return read(source, false); }

	private Recording read(InputStream source, boolean local) throws IOException {
		itemChanges = samples = cells = objects = actors = appearances = terrainValues = 0;
		shots = graphics = 0;
		groundValues = 0;
		motionCoordinates.clear();
		boatRows = boatCorners = boatSamples = 0;
		boatCells = 0;
		loaded.clear();
		crowd.clear();
		deltaMotion = false;
		var recording = new Recording();
		try (PushbackInputStream peek = new PushbackInputStream(source, 2)) {
			int first = peek.read(), second = peek.read();
			if (second >= 0) peek.unread(second);
			if (first >= 0) peek.unread(first);
			InputStream decoded = first == 31 && second == 139 ? new GZIPInputStream(peek, 16384) : peek;
			try (BufferedReader in = new BufferedReader(new InputStreamReader(new LimitedInput(decoded), StandardCharsets.UTF_8))) {
				long consumed = 0;
				String line;
				Scene scene = null;
				double previous = 0;
				var lines = new Lines(in);
				while ((line = lines.next()) != null) {
					if (Thread.currentThread().isInterrupted()) throw new IOException("Loading cancelled.");
					consumed += line.length() + 1;
					if (consumed > MAX_BYTES || ++recording.rows > 250_000) {
						throw new IOException("Recording exceeds the reader budget.");
					}
					if (line.isBlank()) continue;
					JsonObject row;
					try {
						depth(line);
						row = new JsonParser().parse(line).getAsJsonObject();
					} catch (RuntimeException e) {
						throw new IOException("Invalid JSON at line " + recording.rows + ".", e);
					}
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
						JsonObject p = obj(row, "payload");
						if (RowTypes.SCENE.equals(type)) {
							if (recording.scenes.size() >= 128) throw new IOException("Too many scene changes.");
							scene = new Scene(t, str(p, "dimension", scene.dimension));
							loaded.clear();
							crowd.clear();
							recording.scenes.add(scene);
						} else if (RowTypes.MICROPHONE.equals(type)) {
							if (local) recording.voice.add(p, t);
						} else if ("osrs.sound".equals(type)) {
							if (local) recording.sounds.add(p, t);
						} else if (RowTypes.HEAD_ICONS.equals(type)) {
							if (local) recording.review.icons(scene, array(p, "icons"), t);
						} else if (RowTypes.HIT.equals(type)) {
							if (local) recording.review.hit(scene, p, t);
						} else if ("player.death".equals(type)) {
							var actor = row.get("user_id");
							if (local && (actor == null || actor.isJsonPrimitive() && "player".equals(actor.getAsString()))) {
								recording.review.death(t, recording.clipAt);
							}
						}

						else if (!RowTypes.NOT_SHOWN_IN_GAME.contains(type)) {
							parse(recording, scene, type, str(row, "user_id", "player"), t, p);
						}
					} catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException e) {
						throw new IOException("Invalid recording data at line " + recording.rows + ": " + e.getMessage(), e);
					}
				}
			}
		}
		if (recording.scenes.isEmpty() || samples == 0) throw new IOException("The recording has no actor positions to replay.");
		recording.sounds.finish();
		recording.review.finish(recording, local);
		int deckFaces = 0;
		for (var scene : recording.scenes) {
			scene.effects.finish();
			for (var track : scene.boats.values()) {
				for (var boat : track) {
					boat.finish();
					deckFaces += boat.floor.triangles.size();
					if (deckFaces > 100_000) throw new IOException("Too many deck faces.");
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
		JsonObject osrs = obj(row, "osrs");
		if (!RowTypes.HEADER.equals(type) || !MccrSession.GAME.equals(str(row, "game", ""))
			|| !MccrSession.FORMAT.equals(str(row, "format", ""))) {
			throw new IOException("This is not an OSRS Embertide recording (mccr/0.1).");
		}
		recording.revision = integer(osrs, "cache_revision", 0);
		JsonObject clip = obj(row, "clip");
		var reason = clip.get("reason");
		recording.review.deathClip = reason != null && reason.isJsonPrimitive() && "death".equals(reason.getAsString());
		var trigger = clip.get("at_s");
		if (trigger != null && trigger.isJsonPrimitive() && trigger.getAsJsonPrimitive().isNumber()) {
			recording.clipAt = trigger.getAsDouble();
		}
		String encoding = str(osrs, "motion_xy", "");
		deltaMotion = MccrFileRecorder.MOTION_XY.equals(encoding);
		if (!encoding.isEmpty() && !deltaMotion) throw new IOException("Unsupported motion encoding: " + encoding);
		Scene scene = new Scene(0, str(obj(row, "spatial"), "dimension", "osrs:surface"));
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
				var d = track.get(track.size() - 1);
				if (d.end > time && d.x >= x && d.x - x < size && d.y >= y && d.y - y < size) d.end = time;
			}
		} else if (!remove && !scope.equals("baseline") && !scope.equals("spawned")) return;
		for (var e : array(p, "items")) {
			if (itemChanges++ >= 50_000) return;
			if (!e.isJsonArray() || e.getAsJsonArray().size() != 5) continue;
			var a = e.getAsJsonArray();
			int x = ReplayWorldEffects.integer(a.get(0), 65535), y = ReplayWorldEffects.integer(a.get(1), 65535);
			int plane = ReplayWorldEffects.integer(a.get(2), 3), id = ReplayWorldEffects.integer(a.get(3), 65535);
			int quantity = ReplayWorldEffects.integer(a.get(4), Integer.MAX_VALUE);
			if (x < 0 || y < 0 || plane < 0 || id < 0 || quantity <= 0) continue;
			List<Drop> free = null;
			for (var track : slots) {
				var d = track.get(track.size() - 1);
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
				int sky = ReplayWorldEffects.integer(p.get("sky_color"), 0xffffff);
				if (sky >= 0 && r.sky.size() < 100_000) r.sky.add(new Variant(t, sky));
				break;
			case "osrs.ground_items":
				drops(s.drops, p, t);
				break;
			case RowTypes.REGION:
				s.terrain.instance = bool(p, "instance");
				s.terrain.baseX = integer(p, "base_x", 0);
				s.terrain.baseY = integer(p, "base_y", 0);
				break;
			case RowTypes.GROUND:
				if ((groundValues += (long) array(p, "tiles").size()*GroundRows.SIZE) > MAX_GROUND_VALUES) {
					s.terrain.truncated = true;
				} else {
					GroundRows.read(p, s.terrain);
				}
				break;
			case RowTypes.INSTANCE_HEIGHTS:
				if (integer(p, "base_x", 0) != s.terrain.baseX || integer(p, "base_y", 0) != s.terrain.baseY) {
					throw new IOException("Instance heights do not match the region");
				}
				s.terrain.instanceHeights[plane(integer(p, "plane", 0))] = grid(array(p, "heights"), 105, 105, -32768, 32768);
				break;
			case RowTypes.PRESENCE:
				Actor entered = actor(s, user);
				entered.npcId = integer(p, "npc_id", -1);
				if (present(p, "shown_npc_id")) entered.variants.add(new Variant(t, integer(p, "shown_npc_id", -1)));
				break;
			case "osrs.npc_variant":
				if (present(p, "shown_npc_id")) actor(s, user).variants.add(new Variant(t, integer(p, "shown_npc_id", -1)));
				break;
			case RowTypes.LIFECYCLE:
				actor(s, str(p, "actor_id", user)).presence.add(new Presence(t, !"left".equals(str(p, "state", ""))));
				break;
			case RowTypes.APPEARANCE:
				if (++appearances > 40_000) throw new IOException("Too many appearance changes.");
				r.appearances.computeIfAbsent(user, ignored -> new ArrayList<>()).add(new Appearance(t,
					ints(array(p, "equipment_ids"), 12), ints(array(p, "colors"), 5), bool(p, "female"), integer(p, "transformed_npc_id", -1)));
				break;
			case RowTypes.POSITION:
				position(s, user, t, p);
				break;
			case RowTypes.POSES:
				Set<Actor> here = new HashSet<>();
				for (var e : array(p, "poses")) {
					var a = e.getAsJsonArray();
					if (a.size() < 11) throw new IllegalArgumentException("Short pose");
					Actor target = actor(s, a.get(0).getAsString());
					if (!target.id.equals("player") && here.add(target) && !crowd.contains(target)) {
						target.presence.add(new Presence(t, true));
					}
					var sample = new Sample(t, num(a, 1) + .5, num(a, 2) + .5, plane((int) num(a, 3)),
						(int) num(a, 5), (int) num(a, 6), (int) num(a, 8), (int) num(a, 7), (int) num(a, 10));
					if (a.size() > 12 && !a.get(12).isJsonNull()) sample.slot = (int) num(a, 12);
					if (!a.get(9).isJsonNull()) {
						graphic(target, sample, (int) num(a, 9),
							a.size() > 11 && !a.get(11).isJsonNull() ? (int) num(a, 11) : 0);
					}
					add(target, target.poses, sample);
				}

				for (var previous : crowd) {
					if (!here.contains(previous)) previous.presence.add(new Presence(t, false));
				}
				crowd.clear();
				crowd.addAll(here);
				break;
			case "osrs.projectile":
				if (shots < 20_000 && s.effects.projectile(t, p)) shots++;
				break;
			case "osrs.graphics":
				graphics += s.effects.graphics(t, p, 10_000 - graphics);
				break;
			case RowTypes.BOAT:
				boat(s, t, p);
				break;
			case RowTypes.MOTION:
				for (var e : array(p, "samples")) motion(s, t, e.getAsJsonArray());
				for (var e : array(p, "boats")) boatPose(t, e.getAsJsonArray());
				break;
			case RowTypes.SNAPSHOT:
				for (var e : array(p, "cells")) cell(s, e.getAsJsonArray());
				break;
			case RowTypes.OBJECT:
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
		if (entries.size() > 1024 || (objects += entries.size()) > MAX_OBJECTS) throw new IOException("Too many deck objects.");
		Map<String, Scenery> previous = new HashMap<>();
		if (!boat.looks.isEmpty()) {
			for (var object : boat.looks.get(boat.looks.size() - 1).objects) previous.put(object.key(), object);
		}
		var look = new ReplayBoat.Look(t);
		for (var entry : entries) {
			var j = entry.getAsJsonObject();
			Scenery object = scenery(j, t, true);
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
		if (++boatSamples > 1_000_000) throw new IOException("Too many boat motion samples.");
		boat.poses.add(new ReplayBoat.Pose(t, x, y, plane((int) num(a, 3)), atan2(dy, dx)));
	}

	private void position(Scene s, String user, double t, JsonObject p) throws IOException {
		JsonObject o = obj(p, "osrs");
		if (!o.has("world_x") || !o.has("world_y")) return;
		Actor actor = actor(s, user);
		var sample = new Sample(t, number(o, "world_x", 0) + .5, number(o, "world_y", 0) + .5,
			plane(integer(p, "plane", 0)), integer(o, "orientation", 0), integer(o, "animation", -1),
			integer(o, "animation_frame", -1), integer(o, "pose_animation", -1), integer(o, "npc_id", actor.npcId));
		graphic(actor, sample, integer(o, "graphic", -1), integer(o, "graphic_height", 0));
		add(actor, actor.poses, sample);
	}

	private static void graphic(Actor actor, Sample sample, int id, int height) {
		if (id < 0 || id > 65535) return;

		Sample last = actor.poses.isEmpty() ? null : actor.poses.get(actor.poses.size() - 1);
		Presence state = actor.presence.isEmpty() ? null : actor.presence.get(actor.presence.size() - 1);
		if (last != null && last.plane == sample.plane && sample.t - last.t < 2
			&& (state == null || last.t >= state.t) && last.graphic != null && last.graphic.id == id) {
			sample.graphic = last.graphic.height == height ? last.graphic : new Recording.Graphic(id, height, last.graphic.start);
			return;
		}
		sample.graphic = new Recording.Graphic(id, height, sample.t);
	}

	private void motion(Scene s, double t, JsonArray a) throws IOException {
		if (a.size() < 8) throw new IllegalArgumentException("Short motion sample");
		var id = a.get(0).getAsString();
		Actor moving = actor(s, id);
		double x = num(a, 1), y = num(a, 2);
		if (deltaMotion) {
			if (x != rint(x) || y != rint(y) || abs(x) > 200_000_000 || abs(y) > 200_000_000) {
				throw new IOException("Invalid compact motion coordinates");
			}
			long[] last = motionCoordinates.get(id);

			long[] next = {(long) x + (last == null ? 0 : last[0]), (long) y + (last == null ? 0 : last[1])};
			motionCoordinates.put(id, next);
			x = next[0]/1000.0;
			y = next[1]/1000.0;
		}
		add(moving, moving.motion, new Sample(t, x, y, plane((int) num(a, 3)),
			(int) num(a, 4), (int) num(a, 5), (int) num(a, 6), (int) num(a, 7), -1));
	}

	private void cell(Scene s, JsonArray a) throws IOException {
		if (a.size() < 4) throw new IllegalArgumentException("Short ground cell");
		var material = a.get(3).getAsString();
		boolean plain = PLAIN_GROUND.equals(material);
		if (!plain && !material.startsWith(SceneMapper.UNDERLAY) && !material.startsWith(SceneMapper.OVERLAY)) return;
		if (!plain) {
			int materialId = Integer.parseInt(material.substring(material.lastIndexOf(':') + 1));
			if (materialId < 0 || materialId > 65535) throw new IOException("Invalid ground material ID");
		}
		if (++cells > 100_000) throw new IOException("Too many ground cells.");
		int x = (int) num(a, 0), y = -(int) num(a, 2), h = (int) num(a, 1), plane = plane(floorDiv(h, SceneMapper.PLANE_HEIGHT));
		s.ground.put(groundKey(x, y, plane), new Ground(x, y, plane, (h - plane*SceneMapper.PLANE_HEIGHT)*(double) SceneMapper.LOCAL_TILE_SIZE, material));
	}

	private void object(Scene s, double t, String scope, JsonObject j) throws IOException {
		if (++s.objectEntries > MAX_SCENE_OBJECTS || ++objects > MAX_OBJECTS) throw new IOException("Too many scene objects.");
		boolean baseline = "baseline".equals(scope);
		Scenery object = scenery(j, baseline ? s.start : t, !"despawned".equals(scope));
		var track = s.objects.computeIfAbsent(object.key(integer(j, "id", object.id)), ignored -> new ArrayList<>());
		if (baseline && !track.isEmpty()) {
			var previous = track.get(track.size() - 1);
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
		if (id.length() > 256) throw new IOException("Actor identifier is too long.");
		var a = scene.actors.get(id);
		if (a == null) {
			if (++actors > 16_384) throw new IOException("Too many actors.");
			a = new Actor(id);
			scene.actors.put(id, a);
		}
		return a;
	}

	private int[][] grid(JsonArray array, int width, int height, int min, int max) throws IOException {
		if (array.size() != width) throw new IOException("Invalid terrain grid width");
		int[][] result = new int[width][];
		for (int x = 0; x < width; x++) {
			result[x] = ints(array.get(x).getAsJsonArray(), height);
			if (result[x].length != height) throw new IOException("Invalid terrain grid height");
			for (int value : result[x]) {
				if (value < min || value > max) throw new IOException("Invalid terrain grid value");
			}
			if ((terrainValues += height) > 2_000_000) throw new IOException("Terrain grid budget exceeded");
		}
		return result;
	}

	private void add(Actor actor, List<Sample> track, Sample sample) throws IOException {
		if (++samples > 1_000_000) throw new IOException("Too many motion samples.");
		if (abs(sample.x) > 100_000 || abs(sample.y) > 100_000) throw new IOException("Invalid actor coordinates.");
		Sample previous = actor.lastAnimationSample;
		Presence lifecycle = actor.presence.isEmpty() ? null : actor.presence.get(actor.presence.size() - 1);
		if (previous != null && previous.plane == sample.plane && sample.t - previous.t < 2
			&& (lifecycle == null || previous.t >= lifecycle.t)) {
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

		private void counted(int amount) throws IOException {
			if ((count += amount) > MAX_BYTES) throw new IOException("Decompressed recording exceeds 128 MiB.");
		}
	}

	static final class Lines {
		private final BufferedReader input;
		private final char[] chars = new char[16384];
		private int offset, end;

		Lines(BufferedReader input) { this.input = input; }

		String next() throws IOException {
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
				if ((tail == null ? 0 : tail.length()) + count > MAX_LINE) throw new IOException("A recording line exceeds 2 MiB.");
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
		boolean string = false, escaped = false;
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (string) {
				if (escaped) {
					escaped = false;
				} else if (c == '\\') {
					escaped = true;
				} else if (c == '"') {
					string = false;
				}
			} else if (c == '"') {
				string = true;
			} else if ((c == '{' || c == '[') && ++depth > 32) {
				throw new IllegalArgumentException("JSON nesting exceeds 32");
			} else if (c == '}' || c == ']') {
				depth--;
			}
		}
	}

	private static int plane(int value) {
		if (value < 0 || value > 3) throw new IllegalArgumentException("Invalid plane");
		return value;
	}

	private static int[] ints(JsonArray a, int max) {
		if (a.size() > max) throw new IllegalArgumentException("Appearance array is too long");
		var out = new int[a.size()];
		for (int i = 0; i < out.length; i++) out[i] = (int) num(a, i);
		return out;
	}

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
