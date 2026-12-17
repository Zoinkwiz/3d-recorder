package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.util.concurrent.Executor;
import net.runelite.api.Client;

/** One session per open window. Only one frame may be in flight, so a slow render cannot queue stale poses. */
final class FloatingPlayer
{
	private final FloatingScene scene;
	private final FloatingOverlay overlay;
	private final Executor worker;
	private final long token;
	private volatile boolean busy;
	private volatile RuntimeException failure;
	private ReplayCamera lastCamera;
	private double lastTime = -1;
	private long nextRefresh;
	private ReplayRaster raster;
	private BufferedImage back;

	FloatingPlayer(Client client, FloatingOverlay overlay, Executor worker)
	{
		this.scene = new FloatingScene(client);
		this.overlay = overlay;
		this.worker = worker;
		token = overlay.open();
	}

	String status() { return scene.status(); }

	void draw(Recording recording, PlaybackClock clock)
	{
		if (failure != null)
		{
			throw failure;
		}
		overlay.update(clock.time(), clock.duration(), clock.playing());
		ReplayCamera camera = overlay.camera();
		long now = System.nanoTime();
		if (busy || (camera == lastCamera && clock.time() == lastTime && now < nextRefresh))
		{
			return;
		}
		lastTime = clock.time();
		lastCamera = camera;
		FloatingFrame frame = scene.capture(recording, lastTime, camera);
		// Paused frames only need updates for camera input, seeking or outstanding cache requests.
		nextRefresh = now + (scene.pending() ? 40_000_000L : 1_000_000_000L);
		if (frame == null)
		{
			back = overlay.display(token, null, "No recorded actors here");
			return;
		}
		busy = true;
		worker.execute(() ->
		{
			try
			{
				if (raster == null)
				{
					raster = new ReplayRaster();
				}
				if (back == null)
				{
					back = new BufferedImage(ReplayRaster.WIDTH, ReplayRaster.HEIGHT, BufferedImage.TYPE_INT_RGB);
				}
				frame.render(raster, back);
				back = overlay.display(token, back, frame.actors.isEmpty() ? "Waiting for actor models…" : "");
			}
			catch (RuntimeException e)
			{
				failure = e;
			}
			finally
			{
				busy = false;
			}
		});
	}
}
