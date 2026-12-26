package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Private snapshots only. The worker never calls RuneLite or retains a client model. */
final class FloatingFrame
{
	private final float x, y, height;
	private final ReplayCamera camera;
	final List<ReplayFloor> floor = new ArrayList<>();
	final List<ReplayBoat.Placement> decks = new ArrayList<>();
	final List<Instance> actors = new ArrayList<>(), scenery = new ArrayList<>();
	private final Map<Integer, ReplayMesh.Texture> textures;
	private final double brightness;

	FloatingFrame(double x, double y, double height, ReplayCamera camera, Map<Integer, ReplayMesh.Texture> textures, double brightness)
	{
		this.x = (float) x;
		this.y = (float) y;
		this.height = (float) height;
		this.camera = camera;
		this.textures = textures;
		this.brightness = brightness;
	}

	void render(ReplayRaster raster, BufferedImage image)
	{
		raster.setBrightness(brightness);
		raster.reset(image, x + camera.x, y + camera.y, height + 90, camera.yaw, camera.pitch, camera.distance);
		// Let the camera see the recorded player through foreground walls.
		float[][] subject = {raster.project(x * 128, y * 128, height + 45),
			raster.project(x * 128, y * 128, height + 100), raster.project(x * 128, y * 128, height + 155)};
		for (ReplayFloor patch : floor)
		{
			raster.ground(patch, textures);
		}
		for (ReplayBoat.Placement deck : decks)
		{
			raster.deck(deck, textures);
		}
		for (Instance actor : actors)
		{
			raster.contactShadow(actor.x, actor.y, actor.height);
		}
		do
		{
			for (Instance actor : actors)
			{
				raster.mesh(actor, textures, null, true);
			}
			for (Instance object : scenery)
			{
				raster.mesh(object, textures, object.onBoat ? null : subject, false);
			}
		}
		while (raster.repeatForTransparency());
		raster.drawTranslucentFaces();
	}

	static final class Instance
	{
		final ReplayMesh mesh;
		final float x, y, height;
		final int yaw;
		final boolean decoration, onBoat;
		private final Terrain.Tile contour;

		Instance(ReplayMesh mesh, double x, double y, double height, int yaw)
		{
			this(mesh, x, y, height, yaw, false, false, null);
		}

		Instance(ReplayMesh mesh, double x, double y, double height, int yaw, boolean decoration, boolean onBoat, Terrain.Tile contour)
		{
			this.contour = contour;
			this.decoration = decoration;
			this.onBoat = onBoat;
			this.mesh = mesh;
			this.x = (float) x;
			this.y = (float) y;
			this.height = (float) height;
			this.yaw = yaw;
		}

		float ground(float dx, float dz)
		{
			if (contour == null) return height;
			double[] h = contour.heights;
			return (float) Terrain.interpolate(.5 + dx / 128, .5 + dz / 128, h[0], h[1], h[2], h[3]);
		}
	}
}
