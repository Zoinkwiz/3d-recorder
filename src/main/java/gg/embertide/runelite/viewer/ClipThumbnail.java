package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import net.runelite.api.*;
import net.runelite.client.callback.ClientThread;

public final class ClipThumbnail {
	public static final int MAX_BYTES = 56*1024 - 16;
	private static final int MAX_TICKS = 24;
	private static final ReplayCamera CAMERA = ReplayCamera.HOME.zoom(-4);

	private ClipThumbnail() {}

	public static byte[] render(Client client, ClientThread clientThread, byte[] gzip) {
		if (client == null || clientThread == null || gzip == null || gzip.length > RecordingReader.MAX_BYTES) return null;
		CompletableFuture<FloatingFrame> ready = new CompletableFuture<>();
		try {
			Recording recording = new RecordingReader().read(new ByteArrayInputStream(gzip));
			clientThread.invokeLater(new Capture(client, recording, moment(recording), ready));
			var frame = ready.get(1, TimeUnit.SECONDS);
			if (frame == null) return null;
			var image = new BufferedImage(ReplayRaster.WIDTH, ReplayRaster.HEIGHT, BufferedImage.TYPE_INT_RGB);
			frame.render(new ReplayRaster(), image);
			return jpeg(image);
		} catch (InterruptedException cancelled) {
			Thread.currentThread().interrupt();
			return null;
		} catch (IOException | ExecutionException | TimeoutException | RuntimeException unavailable) { return null; } finally { ready.cancel(false); }
	}

	static double moment(Recording recording) {
		double target = recording.clipAt >= 0 && recording.clipAt <= recording.duration
			? Math.max(0, recording.clipAt - .3) : recording.duration/2;
		var player = recording.sceneAt(target).actors.get("player");
		if (player != null && player.sample(target) != null) return target;

		double best = target, distance = Double.POSITIVE_INFINITY;
		for (var scene : recording.scenes) {
			var actor = scene.actors.get("player");
			if (actor == null) continue;
			int left = Recording.floor(actor.poses, target);
			for (int i = Math.max(0, left); i <= left + 1 && i < actor.poses.size(); i++) {
				double time = actor.poses.get(i).t;
				if (Math.abs(time - target) < distance && recording.sceneAt(time) == scene && actor.sample(time) != null) {
					distance = Math.abs(time - target);
					best = time;
				}
			}
		}
		return best;
	}

	private static final class Capture implements BooleanSupplier {
		private final Client client;
		private final Recording recording;
		private final double time;
		private final CompletableFuture<FloatingFrame> ready;
		private FloatingScene scene;
		private int cycle, attempts;

		Capture(Client client, Recording recording, double time, CompletableFuture<FloatingFrame> ready) {
			this.client = client;
			this.recording = recording;
			this.time = time;
			this.ready = ready;
		}

		@Override
		public boolean getAsBoolean() {
			if (ready.isDone()) return true;
			try {
				if (client.getGameState() == GameState.LOGGED_IN) {
					int now = client.getGameCycle();
					if (attempts > 0 && now == cycle) return false;
					cycle = now;
					if (scene == null) scene = new FloatingScene(client);
					FloatingFrame frame = scene.capture(recording, time, CAMERA);
					if (frame != null && ++attempts < MAX_TICKS
						&& (frame.loadingGround || frame.actors.isEmpty() || scene.pending())) return false;
					if (frame != null && !frame.loadingGround && !frame.actors.isEmpty()) {
						ready.complete(frame);
						return true;
					}
				}
			} catch (RuntimeException unavailable) { /* Optional preview, never interrupt a client tick. */ }
			ready.complete(null);
			return true;
		}
	}

	static byte[] jpeg(BufferedImage image) throws IOException {
		var writers = ImageIO.getImageWritersByFormatName("jpeg");
		if (!writers.hasNext()) return null;
		ImageWriter writer = writers.next();
		try {
			var options = writer.getDefaultWriteParam();
			options.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			for (float quality : new float[]{.88f, .68f, .45f, .28f, .16f, .1f}) {
				var bytes = new ByteArrayOutputStream();
				try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
					writer.setOutput(out);
					options.setCompressionQuality(quality);
					writer.write(null, new IIOImage(image, null, null), options);
				}
				if (bytes.size() <= MAX_BYTES) return bytes.toByteArray();
			}
			return null;
		} finally { writer.dispose(); }
	}
}
