package gg.embertide.runelite;

import com.google.gson.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static java.lang.Math.*;
import static gg.embertide.runelite.OsrsCapture.PLAYER;
import static gg.embertide.runelite.OsrsCapture.fields;
import static gg.embertide.runelite.RowTypes.*;

// Rebuild the scene and interface at the cut and trim voice at sample boundaries.
final class ClipWindow {
	static final class Part {
		final long from;
		final JsonObject header;
		final List<ClipHistory.Reset> resets;
		final List<CompletableFuture<ClipHistory.Block>> blocks;

		Part(long from, ClipHistory history) {
			this.from = from;
			header = history.header;
			resets = List.copyOf(history.resets);
			blocks = history.snapshot();
		}
	}
	private final Gson gson;
	private final MccrSession session;
	private final JsonObject header;
	private final PackedRows packed;
	private final List<byte[]> lines = new ArrayList<>();
	private final double duration;
	private final Map<String, JsonObject> latest = new LinkedHashMap<>(), screen = new LinkedHashMap<>();
	private final Map<Integer, Widgets> widgets = new LinkedHashMap<>();
	private final Map<String, JsonElement> motion = new LinkedHashMap<>();
	private long plain;
	private int segment, skip;
	private boolean microphone, position;

	ClipWindow(Gson gson, List<Part> parts, long start, long at, long end, int after, ClipTriggers.Trigger trigger) {
		this.gson = gson;
		duration = seconds(end - start);
		var first = parts.get(0);
		header = first.header.deepCopy();

		for (var reset : first.resets) {
			if (reset.time >= seconds(start - first.from)) break;
			skip = reset.index + 1;
			JsonObject scene = reset.scene;
			header.getAsJsonObject("spatial").add("dimension", scene.get("dimension"));
			header.getAsJsonObject("world").add("world_number", scene.get("world_number"));
			header.getAsJsonObject("osrs").add("world_number", scene.get("world_number"));
			header.getAsJsonObject("osrs").add("instance", scene.get("instance"));
			header.addProperty("place_id", "local:osrs:world:" + scene.get("world_number").getAsInt() + ":" + dimension(header));
		}
		session = new MccrSession(dimension(header), OsrsCapture.MAX_SECONDS);
		session.capturedAt = Instant.parse(header.get("started_at").getAsString()).plusNanos(start - first.from);
		header.addProperty("started_at", session.capturedAt.toString());
		header.addProperty("day", session.capturedAt.toString().substring(0, 10));
		var meta = header.getAsJsonObject("session");
		meta.addProperty("id", session.id);
		meta.addProperty("series", UUID.randomUUID().toString());
		meta.addProperty("title", trigger.title);
		meta.addProperty("duration", duration);
		header.add("clip", trigger.metadata(seconds(at - start), after));
		packed = new PackedRows(new RowEncoder(gson, true));
		write("mccr.capture_start", 0, scope(), PLAYER);
		for (var part : parts) {
			double offset = seconds(part.from - start);
			if (part != first) {
				flushStart();
				var boundary = new JsonObject();
				boundary.addProperty("dimension", dimension(part.header));
				boundary.addProperty("reset", true);
				boundary.add("instance", part.header.getAsJsonObject("osrs").get("instance"));
				boundary.add("world_number", part.header.getAsJsonObject("world").get("world_number"));
				write(SCENE, offset, boundary, PLAYER);
			}
			for (var block : part.blocks) block.join().read(gson, row -> include(row, offset));
		}
		flushStart();
		JsonObject ended = scope();
		ended.addProperty("reason", "clip");
		write("mccr.capture_end", duration, ended, PLAYER);
		flush();
	}

	private static String dimension(JsonObject header) { return header.getAsJsonObject("spatial").get("dimension").getAsString(); }

	private JsonObject scope() {
		return fields("scope", "recording", "dimension", session.dimension);
	}

	private static double seconds(long nanos) { return round(nanos/100000.0)/10000.0; }

	private void include(JsonObject row, double offset) {
		if (skip > 0) { skip--; return; }
		var type = row.get("type").getAsString();
		if ("mccr.capture_start".equals(type) || "mccr.capture_end".equals(type)) return;
		double time = round((offset + row.get("elapsed_s").getAsDouble())*10000)/10000.0;
		if (time > duration) return;
		var payload = row.getAsJsonObject("payload");
		var user = row.get("user_id").getAsString();
		if (MICROPHONE.equals(type)) {
			if (!trimAudio(payload, offset)) return;
			microphone = true;
		} else if (time <= 0 && openingInterface(type, row, payload)) {
			return;
		} else if (time < 0) {
			switch (type) {
				case LIFECYCLE:
					if ("left".equals(payload.get("state").getAsString())) {
						var id = payload.get("actor_id").getAsString();
						motion.remove(id);
						latest.remove(POSITION + "/" + id);
						var crowd = latest.get(POSES + "/" + PLAYER);
						if (crowd != null) {
							var poses = crowd.getAsJsonObject("payload").getAsJsonArray("poses");
							for (int i = poses.size() - 1; i >= 0; i--) {
								if (id.equals(poses.get(i).getAsJsonArray().get(0).getAsString())) poses.remove(i);
							}
						}
					}
					break;
				case OBJECT: case GROUND: case REGION: case INSTANCE_HEIGHTS:
				case SNAPSHOT: case BOAT: case PRESENCE:
				case HEAD_ICONS: case "osrs.scene_loaded": case "osrs.ground_items":
					break;
				case MOTION:
					for (var sample : payload.getAsJsonArray("samples")) {
						motion.put(sample.getAsJsonArray().get(0).getAsString(), sample);
					}
					return;
				case POSITION: case POSES: case APPEARANCE: case "osrs.npc_variant":
				case "osrs.camera": case "osrs.environment": case "osrs.skybox": case "osrs.vitals":
				case "osrs.audio": case "osrs.boss_hp":
					latest.put(type + "/" + user, row);
					return;
				default: return;
			}
		}
		if (time > 0 && (!screen.isEmpty() || !widgets.isEmpty())) flushInterface();
		if (time >= 0 && (!latest.isEmpty() || !motion.isEmpty())) flushScene();
		write(type, max(0, time), payload, user);
	}

	// A click can arrive before an opt-out at the same timestamp. Fold the entire first
	// instant into the screen state before writing any inventory or window from the lead-in.
	private boolean openingInterface(String type, JsonObject row, JsonObject payload) {
		switch (type) {
			case WidgetRows.TYPE:
				if (!payload.has("group")) {
					screen.put(type, row);
					return true;
				}
				int id = payload.get("group").getAsInt();
				if (payload.has("closed")) widgets.remove(id);
				else {
					if (payload.has("whole")) widgets.put(id, new Widgets(payload));
					if (widgets.containsKey(id)) widgets.get(id).update(payload);
				}
				return true;
			case InterfaceRows.INVENTORY: case InterfaceRows.EQUIPMENT: case InterfaceRows.PRAYERS:
			case InterfaceRows.SPELLBOOK: case InterfaceRows.LAYOUT:
				if (InterfaceRows.LAYOUT.equals(type) && payload.has("closed")) {
					screen.clear();
					widgets.clear();
				} else screen.put(type, row);
				return true;
			default: return false;
		}
	}

	private void flushStart() {
		flushScene();
		flushInterface();
	}

	private void flushRows(Map<String, JsonObject> rows) {
		for (var row : rows.values()) {
			write(row.get("type").getAsString(), 0, row.getAsJsonObject("payload"), row.get("user_id").getAsString());
		}
		rows.clear();
	}

	private void flushInterface() {
		flushRows(screen);
		for (var group : widgets.values()) {
			WidgetRows.pages(group.first, group.components.values(), row -> write(WidgetRows.TYPE, 0, row, PLAYER));
		}
		widgets.clear();
	}

	private void flushScene() {
		flushRows(latest);
		if (!motion.isEmpty()) {
			var samples = new JsonArray();
			for (var sample : motion.values()) samples.add(sample);
			write(MOTION, 0, fields("dimension", session.dimension, "samples", samples), PLAYER);
			motion.clear();
		}
	}

	private static final class Widgets {
		final JsonObject first;
		final Map<Integer, JsonObject> components = new LinkedHashMap<>();

		Widgets(JsonObject payload) {
			first = payload.deepCopy();
			first.remove("c");
			first.remove("more");
		}

		void update(JsonObject payload) {
			if (!payload.has("c")) return;
			for (var entry : payload.getAsJsonArray("c")) {
				var item = entry.getAsJsonObject();
				int id = item.get("k").getAsInt() << 12 | (item.has("d") ? item.get("d").getAsInt() + 1 : 0);
				if (item.has("gone")) components.remove(id);
				else if (item.has("type")) components.put(id, item);
				else {
					var current = components.get(id);
					if (current != null) item.entrySet().forEach(e -> current.add(e.getKey(), e.getValue()));
				}
			}
		}
	}

	private boolean trimAudio(JsonObject p, double offset) {
		long second = LongClips.SECOND;
		long time = round((p.get("start_s").getAsDouble() + offset)*second);
		long shift = p.has("timing_ms") ? p.get("timing_ms").getAsLong()*1_000_000L : 0;
		long first = time - max(0, shift);
		long end = round(duration*second);
		if (first + second/10 <= 0 || time >= end) return false;
		if (first < 0 || time + second/10 > end) {
			var pcm = Base64.getDecoder().decode(p.get("pcm16le").getAsString());
			int skip = (int) ((max(0, -first)*Microphone.RATE + second - 1)/second);
			int until = (int) min(pcm.length/2, (end - time)*Microphone.RATE/second);
			if (skip >= until) return false;
			p.addProperty("pcm16le", Base64.getEncoder().encodeToString(Arrays.copyOfRange(pcm, 2*skip, 2*until)));
			time += skip*second/Microphone.RATE;
		}
		p.addProperty("start_s", time/(double) second);
		return true;
	}

	private void write(String type, double time, JsonObject payload, String user) {
		if (SCENE.equals(type)) {
			session.dimension = payload.get("dimension").getAsString();
			payload.addProperty("segment", ++segment);
		}
		if (POSITION.equals(type) && PLAYER.equals(user)) position = true;
		plain += packed.append(lines, session.record(type, time, payload, user));
		if (lines.size() >= ClipHistory.BATCH) flush();
	}

	private void flush() {
		packed.add(lines, plain);
		lines.clear();
		plain = 0;
	}

	CompletableFuture<ClipBuffers.Saved> save(Recorder file) {
		if (!position || packed.oversize || packed.rows + 1 > MccrFileRecorder.MAX_RECORDS
			|| packed.plain + new RowWriter().line(gson, header).length + 1024 > MccrFileRecorder.MAX_BYTES - MccrFileRecorder.END_RESERVE) {
			throw new IllegalStateException("Clip exceeds the replay budget");
		}
		return file.open(header).thenCompose(ignored -> {
			if (!file.adopt(packed)) throw new IllegalStateException("Could not save clip");
			return file.finish();
		}).thenApply(ignored -> new ClipBuffers.Saved(session.id, duration, microphone));
	}
}
