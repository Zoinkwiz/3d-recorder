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
	int sky = ReplayRaster.BACKGROUND;
	boolean loadingGround;
	final List<Instance> drops = new ArrayList<>();
	final List<ReplayFloor> floor = new ArrayList<>();
	final List<ReplayBoat.Placement> decks = new ArrayList<>();
	final List<Instance> underBridge = new ArrayList<>();
	final List<Instance> actors = new ArrayList<>(), effects = new ArrayList<>(), scenery = new ArrayList<>();
	final List<ReplayHit.Marker> hits = new ArrayList<>();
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

	int objectCount() { return scenery.size() + underBridge.size(); }

	void render(ReplayRaster raster, BufferedImage image)
	{
		raster.setBrightness(brightness);
		raster.reset(image, x + camera.x, y + camera.y, height + 90, camera.yaw, camera.pitch, camera.distance, sky);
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
		do
		{
			// The displaced ground can include the paving beneath the actors' feet.
			for (Instance object : underBridge)
			{
				raster.mesh(object, textures, subject, false);
			}
			for (Instance actor : actors)
			{
				raster.contactShadow(actor.x, actor.y, actor.height);
			}
			for (Instance actor : actors)
			{
				raster.mesh(actor, textures, null, true);
			}
			for (Instance item : drops) raster.mesh(item, textures, null, false);
			for (Instance effect : effects)
			{
				raster.mesh(effect, textures, null, false);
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
		// Pitch uses the same 2048 units per turn as yaw. Positive points up.
		final int yaw, pitch;
		final boolean decoration, onBoat;
		final Terrain.Tile contour;

		Instance(ReplayMesh mesh, double x, double y, double height, int yaw)
		{
			this(mesh, x, y, height, yaw, false, false, null);
		}

		Instance(ReplayMesh mesh, double x, double y, double height, int yaw, boolean decoration, boolean onBoat, Terrain.Tile contour)
		{
			this(mesh, x, y, height, yaw, 0, decoration, onBoat, contour);
		}

		Instance(ReplayMesh mesh, double x, double y, double height, int yaw, int pitch)
		{
			this(mesh, x, y, height, yaw, pitch, false, false, null);
		}

		private Instance(ReplayMesh mesh, double x, double y, double height, int yaw, int pitch,
			boolean decoration, boolean onBoat, Terrain.Tile contour)
		{
			this.contour = contour;
			this.decoration = decoration;
			this.onBoat = onBoat;
			this.mesh = mesh;
			this.x = (float) x;
			this.y = (float) y;
			this.height = (float) height;
			this.yaw = yaw;
			this.pitch = pitch;
		}

		float ground(float dx, float dz)
		{
			if (contour == null) return height;
			double[] h = contour.heights;
			return (float) Terrain.interpolate(.5 + dx / 128, .5 + dz / 128, h[0], h[1], h[2], h[3]);
		}
	}
}
