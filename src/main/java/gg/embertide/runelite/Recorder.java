package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;

public interface Recorder
{
	enum State
	{
		IDLE, OPENING, READY, FINISHING, COMPLETE, FAILED
	}

	State state();

	String error();

	String captureId();

	CompletableFuture<Void> open(JsonObject header);

	/** Return false when admission fails; the caller must stop adding observations. */
	boolean enqueue(JsonObject record, boolean control);

	/** Takes rows another recorder already encoded, right after {@link #open}; false when it cannot. */
	default boolean adopt(PackedRows packed) { return false; }

	default boolean full() { return false; }

	CompletableFuture<Void> flush();

	CompletableFuture<Void> finish();

	/** Opens Studio for this recording, where the recorder can. */
	default CompletableFuture<Void> openStudio() { return CompletableFuture.completedFuture(null); }

	default String destination() { return ""; }
}
