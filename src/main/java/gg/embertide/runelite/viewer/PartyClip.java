package gg.embertide.runelite.viewer;

import com.google.gson.*;
import gg.embertide.runelite.MccrFileRecorder;
import gg.embertide.runelite.RowTypes;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.zip.*;

// Accept only gameplay rows from a party. A peer cannot opt in to local voice playback.
public final class PartyClip {
	public static final int MAX_BYTES = 32*1024*1024;
	private static final Set<String> SCENE = Set.of(RowTypes.SCENE, RowTypes.REGION, RowTypes.GROUND,
		RowTypes.INSTANCE_HEIGHTS, RowTypes.LIFECYCLE, RowTypes.PRESENCE, RowTypes.APPEARANCE, RowTypes.POSITION,
		RowTypes.POSES, RowTypes.MOTION, RowTypes.BOAT, RowTypes.SNAPSHOT, RowTypes.OBJECT, "osrs.npc_variant");
	final Recording recording;

	public PartyClip(byte[] bytes) throws IOException {
		if (bytes.length > MAX_BYTES) throw new IOException("Party clip exceeds 32 MiB.");
		recording = new RecordingReader().read(new ByteArrayInputStream(bytes));
	}

	public static byte[] scene(InputStream file) throws IOException {
		var out = new ByteArrayOutputStream();
		try (var rows = new RecordingRows(new GZIPInputStream(file, 16384));
			var zip = new GZIPOutputStream(out)) {
			long expanded = 0;
			MotionReader motion = null;
			double time = 0, written = 0;
			boolean header = true;
			for (JsonObject row; (row = rows.next(null)) != null; ) {
				if (out.size() > MAX_BYTES) throw new IOException("Party clip exceeds the replay budget.");
				var type = row.get("type").getAsString();
				JsonObject clean;
				if (header) {
					header = false;
					if (!RowTypes.HEADER.equals(type)) throw new IOException("Missing recording header.");
					clean = fields(row, "type", "format", "game");
					if (row.has("osrs")) {
						var osrs = fields(row.getAsJsonObject("osrs"), "cache_revision", "motion_xy", "instance");
						if (new JsonPrimitive(MccrFileRecorder.BINARY_MOTION).equals(osrs.get("motion_xy"))) {
							// Party peers may predate the binary codec. Send absolute tile coordinates.
							osrs.remove("motion_xy");
							motion = new MotionReader();
						}
						clean.add("osrs", osrs);
					}
					if (row.has("spatial")) clean.add("spatial", fields(row.getAsJsonObject("spatial"), "dimension"));
				} else {
					if (row.has("elapsed_s")) time = row.get("elapsed_s").getAsDouble();
					if (!SCENE.contains(type)) continue;
					clean = fields(row, "type", "user_id", "payload");
					clean.addProperty("elapsed_s", time);
					written = time;
					if (RowTypes.PRESENCE.equals(type) && row.has("payload")) {
						clean.add("payload", fields(row.getAsJsonObject("payload"), "npc_id", "shown_npc_id"));
					} else if (motion != null && RowTypes.MOTION.equals(type) && row.has("payload")) {
						expand(motion, row.getAsJsonObject("payload"));
					}
				}
				expanded += write(zip, clean, RecordingReader.MAX_BYTES - expanded);
			}
			if (time > written) {
				var end = new JsonObject();
				end.addProperty("type", "mccr.capture_end");
				end.addProperty("elapsed_s", time);
				write(zip, end, RecordingReader.MAX_BYTES - expanded);
			}
		}
		if (out.size() > MAX_BYTES) throw new IOException("Party clip exceeds 32 MiB.");
		return out.toByteArray();
	}

	private static JsonObject fields(JsonObject source, String... names) {
		var result = new JsonObject();
		for (var name : names) if (source.has(name)) result.add(name, source.get(name));
		return result;
	}

	private static void expand(MotionReader motion, JsonObject payload) throws IOException {
		var samples = payload.get("samples");
		if (samples == null) return;
		if (samples.isJsonArray()) {
			for (var sample : samples.getAsJsonArray()) {
				var a = sample.getAsJsonArray();
				if (a.size() < 8) throw new IOException("Short motion sample.");
				long[] xy = motion.coordinates(a.get(0).getAsString(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
				a.set(1, new JsonPrimitive(xy[0]/1000.0));
				a.set(2, new JsonPrimitive(xy[1]/1000.0));
			}
			return;
		}
		var plain = new JsonArray();
		motion.decode(samples, MotionReader.array(plain));
		payload.add("samples", plain);
	}

	private static int write(GZIPOutputStream zip, JsonObject row, long remaining) throws IOException {
		byte[] bytes = row.toString().getBytes(StandardCharsets.UTF_8);
		if (bytes.length > RecordingReader.MAX_LINE || bytes.length + 1 > remaining) {
			throw new IOException("Party clip exceeds the replay budget.");
		}
		zip.write(bytes);
		zip.write('\n');
		return bytes.length + 1;
	}
}
