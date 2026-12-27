package gg.embertide.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Rebuild one self-contained clip on the worker, without changing the batches another save may need. */
final class ClipWindow
{
	static final class Part
	{
		final long from;
		final JsonObject header;
		final List<ClipHistory.Reset> resets;
		final List<CompletableFuture<ClipHistory.Block>> blocks;

		Part(long from, ClipHistory history)
		{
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
	private final Map<String, JsonObject> latest = new LinkedHashMap<>();
	private final Map<Integer, Widgets> widgets = new LinkedHashMap<>();
	private final Map<String, JsonElement> motion = new LinkedHashMap<>();
	private long plain;
	private int segment, skip;
	private boolean microphone, position;

	ClipWindow(Gson gson, List<Part> parts, long start, long at, long end, int after, ClipTriggers.Trigger trigger)
	{
		this.gson = gson;
		duration = seconds(end - start);
		Part first = parts.get(0);
		header = first.header.deepCopy();
		// A short save can start inside a longer checkpoint, after one or more world changes.
		// Start in the last active world without replaying a previous scene at time zero.
		for (ClipHistory.Reset reset : first.resets)
		{
			if (reset.time >= seconds(start - first.from)) { break; }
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
		JsonObject meta = header.getAsJsonObject("session");
		meta.addProperty("id", session.id);
		meta.addProperty("series", UUID.randomUUID().toString());
		meta.addProperty("title", trigger.title);
		meta.addProperty("duration", duration);
		JsonObject clip = new JsonObject();
		clip.addProperty("reason", trigger.reason);
		clip.addProperty("title", trigger.title);
		clip.addProperty("at_s", seconds(at - start));
		clip.addProperty("after_s", after);
		header.add("clip", clip);
		packed = new PackedRows(new RowEncoder(gson, true));
		JsonObject scope = scope();
		write("mccr.capture_start", 0, scope, OsrsCapture.PLAYER);
		for (Part part : parts)
		{
			double offset = seconds(part.from - start);
			if (part != first)
			{
				flushStart();
				JsonObject boundary = new JsonObject();
				boundary.addProperty("dimension", dimension(part.header));
				boundary.addProperty("reset", true);
				boundary.add("instance", part.header.getAsJsonObject("osrs").get("instance"));
				boundary.add("world_number", part.header.getAsJsonObject("world").get("world_number"));
				write(RowTypes.SCENE, offset, boundary, OsrsCapture.PLAYER);
			}
			for (CompletableFuture<ClipHistory.Block> block : part.blocks)
			{
				block.join().read(gson, row -> include(row, offset));
			}
		}
		flushStart();
		JsonObject ended = scope();
		ended.addProperty("reason", "clip");
		write("mccr.capture_end", duration, ended, OsrsCapture.PLAYER);
		flush();
	}

	private static String dimension(JsonObject header) { return header.getAsJsonObject("spatial").get("dimension").getAsString(); }

	private JsonObject scope()
	{
		JsonObject scope = new JsonObject();
		scope.addProperty("scope", "recording");
		scope.addProperty("dimension", session.dimension);
		return scope;
	}

	private static double seconds(long nanos) { return Math.round(nanos / 100000.0) / 10000.0; }

	private void include(JsonObject row, double offset)
	{
		if (skip > 0) { skip--; return; }
		String type = row.get("type").getAsString();
		if ("mccr.capture_start".equals(type) || "mccr.capture_end".equals(type)) { return; }
		double time = Math.round((offset + row.get("elapsed_s").getAsDouble()) * 10000) / 10000.0;
		if (time > duration) { return; }
		JsonObject payload = row.getAsJsonObject("payload");
		String user = row.get("user_id").getAsString();
		if (RowTypes.MICROPHONE.equals(type))
		{
			if (!trimAudio(payload, offset)) { return; }
			microphone = true;
		}
		else if (time < 0)
		{
			// Reconstruct the opening state. No old clicks, speech, hits, sounds, chat, drops or milestones.
			switch (type)
			{
				case RowTypes.LIFECYCLE:
					if ("left".equals(payload.get("state").getAsString()))
					{
						String id = payload.get("actor_id").getAsString();
						motion.remove(id);
						latest.remove(RowTypes.POSITION + "/" + id);
						JsonObject crowd = latest.get(RowTypes.POSES + "/" + OsrsCapture.PLAYER);
						if (crowd != null)
						{
							JsonArray poses = crowd.getAsJsonObject("payload").getAsJsonArray("poses");
							for (int i = poses.size() - 1; i >= 0; i--)
							{
								if (id.equals(poses.get(i).getAsJsonArray().get(0).getAsString())) { poses.remove(i); }
							}
						}
					}
					break;
				case RowTypes.OBJECT: case RowTypes.GROUND: case RowTypes.REGION: case RowTypes.INSTANCE_HEIGHTS:
				case RowTypes.SNAPSHOT: case RowTypes.BOAT: case RowTypes.PRESENCE:
				case RowTypes.HEAD_ICONS: case "osrs.scene_loaded": case "osrs.ground_items":
					break;
				case RowTypes.MOTION:
					for (JsonElement sample : payload.getAsJsonArray("samples"))
					{
						motion.put(sample.getAsJsonArray().get(0).getAsString(), sample);
					}
					return;
				case WidgetRows.TYPE:
					if (payload.has("group"))
					{
						int id = payload.get("group").getAsInt();
						if (payload.has("closed")) { widgets.remove(id); }
						else
						{
							if (payload.has("whole")) { widgets.put(id, new Widgets(payload)); }
							if (widgets.containsKey(id)) { widgets.get(id).update(payload); }
						}
						return;
					}
					latest.put(type, row);
					return;
				case RowTypes.POSITION: case RowTypes.POSES: case RowTypes.APPEARANCE: case "osrs.npc_variant":
				case "osrs.camera": case "osrs.environment": case "osrs.skybox": case "osrs.vitals":
				case "osrs.audio": case "osrs.boss_hp": case InterfaceRows.INVENTORY: case InterfaceRows.EQUIPMENT:
				case InterfaceRows.PRAYERS: case InterfaceRows.SPELLBOOK: case InterfaceRows.LAYOUT:
					latest.put(type + "/" + user, row);
					return;
				default: return;
			}
		}
		if (time >= 0 && (!latest.isEmpty() || !widgets.isEmpty() || !motion.isEmpty())) { flushStart(); }
		write(type, Math.max(0, time), payload, user);
	}

	private void flushStart()
	{
		for (JsonObject row : latest.values())
		{
			write(row.get("type").getAsString(), 0, row.getAsJsonObject("payload"), row.get("user_id").getAsString());
		}
		latest.clear();
		for (Widgets group : widgets.values()) { group.emit(this); }
		widgets.clear();
		if (!motion.isEmpty())
		{
			JsonArray samples = new JsonArray();
			for (JsonElement sample : motion.values()) { samples.add(sample); }
			JsonObject payload = new JsonObject();
			payload.addProperty("dimension", session.dimension);
			payload.add("samples", samples);
			write(RowTypes.MOTION, 0, payload, OsrsCapture.PLAYER);
			motion.clear();
		}
	}

	/** Only the visible state at the cut survives, including partial updates to a group. */
	private static final class Widgets
	{
		final JsonObject first;
		final Map<Integer, JsonObject> components = new LinkedHashMap<>();

		Widgets(JsonObject payload)
		{
			first = payload.deepCopy();
			first.remove("c");
			first.remove("more");
		}

		void update(JsonObject payload)
		{
			if (!payload.has("c")) { return; }
			for (JsonElement entry : payload.getAsJsonArray("c"))
			{
				JsonObject item = entry.getAsJsonObject();
				int id = item.get("k").getAsInt() << 12 | (item.has("d") ? item.get("d").getAsInt() + 1 : 0);
				if (item.has("gone")) { components.remove(id); }
				else if (item.has("type")) { components.put(id, item); }
				else if (components.containsKey(id)) { item.entrySet().forEach(e -> components.get(id).add(e.getKey(), e.getValue())); }
			}
		}

		void emit(ClipWindow window)
		{
			JsonObject row = first;
			for (JsonObject component : components.values())
			{
				if (!row.has("c")) { row.add("c", new JsonArray()); }
				if (row.getAsJsonArray("c").size() == WidgetRows.PER_ROW)
				{
					row.addProperty("more", true);
					window.write(WidgetRows.TYPE, 0, row, OsrsCapture.PLAYER);
					row = new JsonObject();
					row.add("group", first.get("group"));
					row.add("dimension", first.get("dimension"));
					row.add("c", new JsonArray());
				}
				row.getAsJsonArray("c").add(component);
			}
			window.write(WidgetRows.TYPE, 0, row, OsrsCapture.PLAYER);
		}
	}

	private boolean trimAudio(JsonObject p, double offset)
	{
		// Round to whole nanoseconds before cutting. Floating-point subtraction at a checkpoint can
		// otherwise move a sample lying exactly on the boundary to the wrong side.
		long second = LongClips.SECOND;
		long time = Math.round((p.get("start_s").getAsDouble() + offset) * second);
		long shift = p.has("timing_ms") ? p.get("timing_ms").getAsLong() * 1_000_000L : 0;
		long first = time - Math.max(0, shift);
		long end = Math.round(duration * second);
		if (first + second / 10 <= 0 || time >= end) { return false; }
		if (first < 0 || time + second / 10 > end)
		{
			byte[] pcm = Base64.getDecoder().decode(p.get("pcm16le").getAsString());
			int skip = (int) ((Math.max(0, -first) * Microphone.RATE + second - 1) / second);
			int until = (int) Math.min(pcm.length / 2, (end - time) * Microphone.RATE / second);
			if (skip >= until) { return false; }
			p.addProperty("pcm16le", Base64.getEncoder().encodeToString(Arrays.copyOfRange(pcm, 2 * skip, 2 * until)));
			time += skip * second / Microphone.RATE;
		}
		p.addProperty("start_s", time / (double) second);
		return true;
	}

	private void write(String type, double time, JsonObject payload, String user)
	{
		if (RowTypes.SCENE.equals(type))
		{
			session.dimension = payload.get("dimension").getAsString();
			payload.addProperty("segment", ++segment);
		}
		if (RowTypes.POSITION.equals(type) && OsrsCapture.PLAYER.equals(user)) { position = true; }
		lines.add(packed.encoder.encode(session.record(type, time, payload, user)));
		plain += packed.encoder.plain();
		packed.encoder.kept();
		if (lines.size() >= ClipHistory.BATCH) { flush(); }
	}

	private void flush()
	{
		packed.add(lines, plain);
		lines.clear();
		plain = 0;
	}

	CompletableFuture<ClipBuffers.Saved> save(Recorder file)
	{
		if (!position || packed.rows + 1 > MccrFileRecorder.MAX_RECORDS
			|| packed.plain + new RowWriter().line(gson, header).length + 1024 > MccrFileRecorder.MAX_BYTES - MccrFileRecorder.END_RESERVE)
		{
			throw new IllegalStateException("Clip exceeds the replay budget");
		}
		return file.open(header).thenCompose(ignored ->
		{
			if (!file.adopt(packed)) { throw new IllegalStateException("Could not save clip"); }
			return file.finish();
		}).thenApply(ignored -> new ClipBuffers.Saved(session.id, duration, microphone));
	}
}
