package gg.embertide.runelite;

import com.google.gson.*;

// Stage all history together. A row refused by the budget must have no effect on the next row.
final class RowEncoder {
	private final Gson gson;
	private final BinaryMotion binary;
	private final MotionClock clock = new MotionClock();
	private final RowWriter text = new RowWriter();
	private Template template, staged;
	private int plain;
	private boolean microphone, pendingMicrophone;

	boolean hasMicrophone() { return microphone; }
	boolean raw() { return binary != null; }

	RowEncoder(Gson gson, boolean compact) {
		this.gson = gson;
		this.binary = compact ? new BinaryMotion(gson) : null;
	}

	static boolean compacts(JsonObject header) { return header.has("osrs") && header.get("osrs").isJsonObject(); }

	byte[] encode(JsonObject record) {
		var type = record.get("type");
		String name = type != null && type.isJsonPrimitive() ? type.getAsString() : "";
		pendingMicrophone = RowTypes.MICROPHONE.equals(name);
		if (!raw()) {
			byte[] line = text.line(gson, record);
			plain = line.length;
			return line;
		}
		discard();
		if (RowTypes.MOTION.equals(name) && record.has("payload") && record.get("payload").isJsonObject()) {
			byte[] frame = motion(record, record.getAsJsonObject("payload"));
			if (frame != null) return frame;
			discard();
		}
		boolean header = RowTypes.HEADER.equals(name);
		if (header && compacts(record) && record.getAsJsonObject("osrs").has("motion_xy")) {
			record = record.deepCopy();
			record.getAsJsonObject("osrs").remove("motion_xy");
		}
		byte[] frame = text.json(gson, record, header);
		plain = text.length() + 1;
		return frame;
	}

	private byte[] motion(JsonObject row, JsonObject payload) {
		var samples = payload.get("samples");
		var boats = payload.get("boats");
		if (samples == null || !samples.isJsonArray() || (boats != null && !boats.isJsonArray()) || !clock.stage(row)) return null;
		var frame = binary.bytes;
		frame.start();
		int tag;
		int timeBytes = clock.jsonLength(row);
		if (clock.increment() > 0 && template != null && template.matches(row, payload)) {
			tag = RawFrames.DELTA;
			frame.put(clock.increment());
			frame.put(clock.tickDelta());
			int residual = clock.correction();
			frame.put((residual << 1) ^ (residual >> 31));
			staged = template;
		} else {
			tag = RawFrames.ANCHOR;
			staged = new Template(row, payload);
			int anchor = text.blob(gson, staged.row, frame);
			// Subtract the original clock spelling. Decoded elapsed time is always a double.
			staged.fixed = anchor - row.get("id").getAsString().length()
				- row.get("ts").getAsString().length() - row.get("elapsed_s").getAsString().length() - 2;
		}
		plain = staged.fixed + timeBytes + 1;
		if (boats != null) {
			tag |= RawFrames.BOATS;
			int length = text.blob(gson, boats, frame);
			plain += ",\"boats\":".length() + length;
		}
		if (!binary.pack(samples.getAsJsonArray()) || frame.oversize()) return null;
		plain += binary.plain();
		return frame.finish(tag);
	}

	int plain() { return plain; }

	private void discard() {
		binary.discard();
		clock.discard();
		staged = null;
	}

	void kept() {
		microphone |= pendingMicrophone;
		if (staged == null) return;
		binary.kept();
		clock.kept();
		template = staged;
		staged = null;
	}

	// Snapshot metadata only. A change of dimension, user or extension starts a new anchor.
	private static final class Template {
		final JsonObject row = new JsonObject(), payload = new JsonObject();
		int fixed;

		Template(JsonObject source, JsonObject data) {
			for (var entry : source.entrySet()) {
				String key = entry.getKey();
				row.add(key, "payload".equals(key) ? payload : entry.getValue().deepCopy());
			}
			for (var entry : data.entrySet()) {
				String key = entry.getKey();
				if (!"boats".equals(key)) payload.add(key, "samples".equals(key) ? new JsonArray() : entry.getValue().deepCopy());
			}
		}

		boolean matches(JsonObject source, JsonObject data) {
			if (source.size() != row.size() || data.size() != payload.size() + (data.has("boats") ? 1 : 0)) return false;
			for (var entry : row.entrySet()) {
				String key = entry.getKey();
				if ("id".equals(key) || "ts".equals(key) || "elapsed_s".equals(key) || "payload".equals(key)) continue;
				if (!entry.getValue().equals(source.get(key))) return false;
			}
			for (var entry : payload.entrySet()) {
				String key = entry.getKey();
				if (!"samples".equals(key) && !entry.getValue().equals(data.get(key))) return false;
			}
			return true;
		}
	}
}
