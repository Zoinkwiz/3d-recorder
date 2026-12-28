package gg.embertide.runelite.viewer;

import com.google.gson.*;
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
		try (BufferedReader in = new BufferedReader(new InputStreamReader(
			new RecordingReader.LimitedInput(new GZIPInputStream(file, 16384)), StandardCharsets.UTF_8));
			var zip = new GZIPOutputStream(out)) {
			int count = 0;
			double time = 0, written = 0;
			var parser = new JsonParser();
			var lines = new RecordingReader.Lines(in);
			for (String line; (line = lines.next()) != null; ) {
				if (Thread.currentThread().isInterrupted() || ++count > 250_000 || out.size() > MAX_BYTES) {
					throw new IOException("Party clip exceeds the replay budget.");
				}
				RecordingReader.depth(line);
				var row = parser.parse(line).getAsJsonObject();
				var type = row.get("type").getAsString();
				JsonObject clean;
				if (count == 1) {
					if (!RowTypes.HEADER.equals(type)) throw new IOException("Missing recording header.");
					clean = fields(row, "type", "format", "game");
					if (row.has("osrs")) clean.add("osrs", fields(row.getAsJsonObject("osrs"), "cache_revision", "motion_xy", "instance"));
					if (row.has("spatial")) clean.add("spatial", fields(row.getAsJsonObject("spatial"), "dimension"));
				} else {
					if (row.has("elapsed_s")) time = row.get("elapsed_s").getAsDouble();
					if (!SCENE.contains(type)) continue;
					clean = fields(row, "type", "user_id", "payload");
					clean.addProperty("elapsed_s", time);
					written = time;
					if (RowTypes.PRESENCE.equals(type) && row.has("payload")) {
						clean.add("payload", fields(row.getAsJsonObject("payload"), "npc_id", "shown_npc_id"));
					}
				}
				write(zip, clean);
			}
			if (time > written) {
				var end = new JsonObject();
				end.addProperty("type", "mccr.capture_end");
				end.addProperty("elapsed_s", time);
				write(zip, end);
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

	private static void write(GZIPOutputStream zip, JsonObject row) throws IOException {
		zip.write(row.toString().getBytes(StandardCharsets.UTF_8));
		zip.write('\n');
	}
}
