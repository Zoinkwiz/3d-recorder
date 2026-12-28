package gg.embertide.runelite;

import com.google.gson.*;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import static java.lang.Math.*;

public final class MccrSession {
	public static final String FORMAT = "mccr/0.1";
	public static final String PROFILE = "e4d.spatial/1";
	public static final String SOURCE = "osrs.runelite";
	public static final String VERSION = "0.10.0-SNAPSHOT";
	public static final String RECORDER = "embertide-runelite/" + VERSION;
	public static final String GAME = "osrs";
	public final String id;
	public Instant capturedAt;
	public String dimension;
	private long startedNanos;
	private final double maxSeconds;
	private int serial;
	private double lastRecordTime;
	private LongSupplier nanos = System::nanoTime;
	private Supplier<Instant> wall = Instant::now;
	private Instant tsBase;
	private double tsTime = -1;
	private String ts;
	private final Map<String, String> sessionIds = new HashMap<>();

	public MccrSession(String dimension, double maxSeconds) {
		this.id = "osrs-" + UUID.randomUUID();
		this.dimension = dimension;
		this.maxSeconds = maxSeconds;
		this.capturedAt = Instant.now();
		this.startedNanos = System.nanoTime();
	}

	void clock(LongSupplier nanos, Supplier<Instant> wall) {
		this.nanos = nanos;
		this.wall = wall;
	}

	public void rebase() {
		capturedAt = wall.get();
		startedNanos = nanos.getAsLong();
	}

	long startNanos() { return startedNanos; }

	public double time() {
		double seconds = elapsed(nanos.getAsLong());
		seconds = max(0, min(maxSeconds, seconds));
		return round(seconds*10000.0)/10000.0;
	}

	double elapsed(long sampleNanos) { return (sampleNanos - startedNanos)/1_000_000_000.0; }

	public JsonObject record(String type, double t, JsonObject payload, String user) {
		t = max(lastRecordTime, max(0, min(maxSeconds, t)));
		lastRecordTime = t;
		if (t != tsTime || capturedAt != tsBase) {
			ts = capturedAt.plusNanos((long) (t*1_000_000_000L)).toString();
			tsTime = t;
			tsBase = capturedAt;
		}
		var row = new JsonObject();
		row.addProperty("id", id + ":r" + (++serial));
		row.addProperty("ts", ts);
		row.addProperty("elapsed_s", t);
		row.addProperty("source", SOURCE);
		row.addProperty("confidence", 1);
		row.addProperty("session_id", sessionIds.computeIfAbsent(user, who -> id + "/" + who));
		row.addProperty("user_id", user);
		row.add("character_id", JsonNull.INSTANCE);
		var salience = new JsonObject();
		salience.addProperty("rule_score", 0);
		salience.addProperty("first_time", false);
		salience.addProperty("danger", 0);
		row.add("salience_hints", salience);
		row.add("coverage", JsonNull.INSTANCE);
		row.addProperty("type", type);
		row.add("payload", payload);
		if (type.equals("world.event")) row.add("caused_by", new JsonArray());
		return row;
	}
}
