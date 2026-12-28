package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.util.*;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Scene;
import net.runelite.api.WorldView;

// One loaded scene for overlapping short clips. The worker may still be reading
// any published JSON. Share only immutable payloads, never live capture state.
final class SceneSnapshot {
	private Scene scene;
	private int baseX, baseY, world;
	private String dimension;
	private List<JsonObject> terrain;

	@RequiredArgsConstructor
	private static final class ObjectRow {
		final long tile, signature;
		final JsonObject data;
	}

	private List<ObjectRow> previous, current = List.of();
	private int cursor;

	void begin(WorldView view, String dimension, int world, boolean fresh) {
		if (scene != view.getScene() || baseX != view.getBaseX() || baseY != view.getBaseY()
			|| this.world != world || !dimension.equals(this.dimension)) {
			scene = view.getScene();
			baseX = view.getBaseX();
			baseY = view.getBaseY();
			this.world = world;
			this.dimension = dimension;
			terrain = GroundRows.of(view, dimension);
			current = List.of();
		}
		if (fresh) {
			previous = current;
			current = new ArrayList<>(previous.size());
			cursor = 0;
		}
	}

	// Release objects that disappeared as soon as the new scan is complete.
	List<JsonObject> finish() {
		previous = null;
		return terrain;
	}

	// Match the scan order so a placement or removal only affects its own tile.
	JsonObject object(long signature, int x, int y, int plane) {
		long tile = SceneMapper.key(plane, x, y);
		while (cursor < previous.size() && previous.get(cursor).tile < tile) cursor++;
		ObjectRow row = cursor < previous.size() ? previous.get(cursor) : null;
		if (row != null && row.tile == tile && row.signature == signature) cursor++;
		else row = new ObjectRow(tile, signature, OsrsCapture.entry(signature, x, y, plane));
		current.add(row);
		return row.data;
	}
}
