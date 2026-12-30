package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.util.concurrent.Executor;
import net.runelite.api.Client;

final class FloatingPlayer {
	private final FloatingScene scene;
	private final FloatingOverlay overlay;
	private final Executor worker;
	private final long token;
	private volatile boolean busy;
	private volatile RuntimeException failure;
	private ReplayCamera lastCamera;
	private double lastTime = -1;
	private long nextRefresh;
	private volatile long seekVersion;
	private ReplayRaster raster;
	private BufferedImage back;

	FloatingPlayer(Client client, FloatingOverlay overlay, Executor worker) {
		this.scene = new FloatingScene(client);
		this.overlay = overlay;
		this.worker = worker;
		token = overlay.open();
	}

	String status() { return scene.status(); }

	void draw(Recording recording, PlaybackClock clock) {
		if (failure != null) throw failure;

		synchronized (overlay) {
			if (seekVersion != clock.seekVersion()) {
				seekVersion = clock.seekVersion();
				lastTime = -1;
			}
			if (scene.showHits != overlay.hits()) {
				scene.showHits = overlay.hits();
				lastTime = -1;
			}
			overlay.update(clock.time(), clock.duration(), clock.playing());
		}
		ReplayCamera camera = overlay.camera();
		long now = System.nanoTime();
		if (!busy && (camera != lastCamera || clock.time() != lastTime || now >= nextRefresh)) {
			submit(recording, clock.time(), camera, now);
		}

		if (clock.playing() || scene.pending()) scene.prewarm(recording, clock.time(), now, clock.playing());
	}

	private void submit(Recording recording, double time, ReplayCamera camera, long now) {
		lastTime = time;
		lastCamera = camera;
		FloatingFrame frame = scene.capture(recording, lastTime, camera);

		nextRefresh = now + (scene.pending() ? 40_000_000L : 1_000_000_000L);
		if (frame == null) {
			back = overlay.display(token, null, "No recorded actors here");
			return;
		}
		if (frame.loadingGround) {
			nextRefresh = now;
			BufferedImage previous = overlay.display(token, null, "Loading scene…");
			if (previous != null) back = previous;
			return;
		}
		long version = seekVersion;
		busy = true;
		worker.execute(() -> {
			try {
				if (version != seekVersion) return;
				if (raster == null) raster = new ReplayRaster();
				if (back == null) back = new BufferedImage(ReplayRaster.WIDTH, ReplayRaster.HEIGHT, BufferedImage.TYPE_INT_RGB);
				frame.render(raster, back);
				for (var hit : frame.hits) hit.project(raster);

				synchronized (overlay) {
					if (version == seekVersion) {
						back = overlay.display(token, back, frame.actors.isEmpty() ? "Waiting for actor models…" : "",
							frame.hits, recording.screen, time);
					}
				}
			} catch (RuntimeException e) {
				failure = e;
			} finally {
				busy = false;
			}
		});
	}
}
