package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;

public interface Recorder {
	enum State {
		IDLE, READY, FINISHING, COMPLETE, FAILED
	}

	State state();

	String error();

	CompletableFuture<Void> open(JsonObject header);

	boolean enqueue(JsonObject record, boolean control);

	default boolean adopt(PackedRows packed) { return false; }

	default boolean full() { return false; }

	CompletableFuture<Void> finish();

	default CompletableFuture<Void> openStudio() { return CompletableFuture.completedFuture(null); }
}
