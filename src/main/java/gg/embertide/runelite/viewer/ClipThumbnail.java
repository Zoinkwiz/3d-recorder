package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;

/** One image from the replay scene. Never reads the live canvas, interface, chat or overlays. */
public final class ClipThumbnail
{
	/** Leave at least 8 KiB of the media service's 64 KiB probe for the recording header. */
	public static final int MAX_BYTES = 56 * 1024 - 16;
	private static final int MAX_TICKS = 24;
	private static final ReplayCamera CAMERA = ReplayCamera.HOME.zoom(-4);

	private ClipThumbnail() {}

	/** Called only by the upload worker. A missing thumbnail must not prevent sharing. */
	public static byte[] render(Client client, ClientThread clientThread, byte[] gzip)
	{
		if (client == null || clientThread == null || gzip == null || gzip.length > RecordingReader.MAX_BYTES) return null;
		CompletableFuture<FloatingFrame> ready = new CompletableFuture<>();
		try
		{
			Recording recording = new RecordingReader().read(new ByteArrayInputStream(gzip));
			clientThread.invokeLater(new Capture(client, recording, moment(recording), ready));
			FloatingFrame frame = ready.get(1, TimeUnit.SECONDS);
			if (frame == null) return null;
			BufferedImage image = new BufferedImage(ReplayRaster.WIDTH, ReplayRaster.HEIGHT, BufferedImage.TYPE_INT_RGB);
			frame.render(new ReplayRaster(), image);
			return jpeg(image);
		}
		catch (InterruptedException cancelled)
		{
			Thread.currentThread().interrupt();
			return null;
		}
		catch (IOException | ExecutionException | TimeoutException | RuntimeException unavailable) { return null; }
		finally { ready.cancel(false); }
	}

	/** Half a game tick before the trigger usually shows the action before a death or teleport. */
	static double moment(Recording recording)
	{
		double target = recording.clipAt >= 0 && recording.clipAt <= recording.duration
			? Math.max(0, recording.clipAt - .3) : recording.duration / 2;
		Recording.Actor player = recording.sceneAt(target).actors.get("player");
		if (player != null && player.sample(target) != null) return target;

		// A short recording may start with a loading screen or straddle a scene change.
		double best = target, distance = Double.POSITIVE_INFINITY;
		for (Recording.Scene scene : recording.scenes)
		{
			Recording.Actor actor = scene.actors.get("player");
			if (actor == null) continue;
			int left = Recording.floor(actor.poses, target);
			for (int i = Math.max(0, left); i <= left + 1 && i < actor.poses.size(); i++)
			{
				double time = actor.poses.get(i).t;
				if (Math.abs(time - target) < distance && recording.sceneAt(time) == scene && actor.sample(time) != null)
				{
					distance = Math.abs(time - target);
					best = time;
				}
			}
		}
		return best;
	}

	/** Returning false keeps one callback queued for a later client tick while cache models arrive. */
	private static final class Capture implements BooleanSupplier
	{
		private final Client client;
		private final Recording recording;
		private final double time;
		private final CompletableFuture<FloatingFrame> ready;
		private FloatingScene scene;
		private int cycle, attempts;

		Capture(Client client, Recording recording, double time, CompletableFuture<FloatingFrame> ready)
		{
			this.client = client;
			this.recording = recording;
			this.time = time;
			this.ready = ready;
		}

		@Override
		public boolean getAsBoolean()
		{
			if (ready.isDone()) return true;
			try
			{
				if (client.getGameState() == GameState.LOGGED_IN)
				{
					int now = client.getGameCycle();
					if (attempts > 0 && now == cycle) return false;
					cycle = now;
					if (scene == null) scene = new FloatingScene(client);
					FloatingFrame frame = scene.capture(recording, time, CAMERA);
					if (frame != null && ++attempts < MAX_TICKS
						&& (frame.loadingGround || frame.actors.isEmpty() || scene.pending())) return false;
					if (frame != null && !frame.loadingGround && !frame.actors.isEmpty())
					{
						ready.complete(frame);
						return true;
					}
				}
			}
			catch (RuntimeException unavailable) { /* Optional preview, never interrupt a client tick. */ }
			ready.complete(null);
			return true;
		}
	}

	/** Keep the JPEG in memory, lowering quality only for an unusually busy frame. */
	static byte[] jpeg(BufferedImage image) throws IOException
	{
		Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
		if (!writers.hasNext()) return null;
		ImageWriter writer = writers.next();
		try
		{
			ImageWriteParam options = writer.getDefaultWriteParam();
			options.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			for (float quality : new float[]{.88f, .68f, .45f, .28f, .16f, .1f})
			{
				ByteArrayOutputStream bytes = new ByteArrayOutputStream();
				try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes))
				{
					writer.setOutput(out);
					options.setCompressionQuality(quality);
					writer.write(null, new IIOImage(image, null, null), options);
				}
				if (bytes.size() <= MAX_BYTES) return bytes.toByteArray();
			}
			return null;
		}
		finally { writer.dispose(); }
	}
}
