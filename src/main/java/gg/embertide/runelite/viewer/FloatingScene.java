package gg.embertide.runelite.viewer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Animation;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.TextureProvider;

/** Client-thread side of the window. Keep a moving neighbourhood, even for a multi-hour recording. */
final class FloatingScene
{
	private static final int MAX_ACTORS = 48, MAX_OBJECTS = 768;
	private static final long MESH_BUDGET = 24L * 1024 * 1024;
	private final Client client;
	private final CacheModels models;
	private final Map<Long, ReplayFloor> floor = new LinkedHashMap<>();
	private final Map<Object, Pose> meshes = new LinkedHashMap<>(128, .75f, true);
	private final Map<Integer, ReplayMesh.Texture> textures = new HashMap<>();
	private final Map<Integer, Long> retry = new HashMap<>();
	private final List<List<Recording.Scenery>> nearby = new ArrayList<>();
	private Recording.Scene scene;
	private int blockX, blockY, plane = -1;
	private long bytes, deadline;
	private int pending, copies, patches, faces, cursor, textureLoads;
	private boolean firstCopy;
	private double brightness = ReplayRaster.DEFAULT_BRIGHTNESS;
	private String status = "";

	FloatingScene(Client client)
	{
		this.client = client;
		models = new CacheModels(client, 1024);
	}

	String status() { return status; }
	boolean pending() { return pending > 0; }

	FloatingFrame capture(Recording recording, double time, ReplayCamera camera)
	{
		Recording.Scene now = recording.sceneAt(time);
		Recording.Sample origin = now.origin(time);
		if (now != scene)
		{
			scene = now;
			plane = -1;
			floor.clear();
			nearby.clear();
		}
		pending = faces = 0;
		if (origin == null)
		{
			status = "No actors at this point. Try another moment.";
			return null;
		}
		models.snapshotGround(scene);
		// Reserve independent work for new actors, moving poses and scenery. In a busy
		// scene the nearest actors can change pose every single frame.
		beginGroup(5);
		textureLoads = 3;
		patches = 3;
		deadline = System.nanoTime() + 3_000_000L;
		int bx = (int) Math.floor((origin.x + camera.x) / ReplayFloor.SIZE);
		int by = (int) Math.floor((origin.y + camera.y) / ReplayFloor.SIZE);
		boolean moved = bx != blockX || by != blockY || origin.plane != plane;
		if (moved)
		{
			blockX = bx;
			blockY = by;
			plane = origin.plane;
			nearby.clear();
		}

		TextureProvider provider = client.getTextureProvider();
		if (provider != null && provider.getBrightness() != brightness)
		{
			brightness = provider.getBrightness();
			textures.clear();
		}
		// Copy the texture table after populating it. Texture pixels are private and never mutated.
		Map<Integer, ReplayMesh.Texture> table = new HashMap<>();
		FloatingFrame frame = new FloatingFrame(origin.x, origin.y, scene.height(origin.x, origin.y, plane), camera, table, brightness);
		actors(recording, time, origin, frame);
		// Warm the centre of the view before its edges.
		for (int ring = 0; ring <= 2; ring++)
		{
			for (int dx = -ring; dx <= ring; dx++)
			{
				for (int dy = -ring; dy <= ring; dy++)
				{
					if (Math.max(Math.abs(dx), Math.abs(dy)) == ring)
					{
						patch(frame, bx + dx, by + dy, moved);
					}
				}
			}
		}
		beginGroup(4);
		scenery(time, frame);
		table.putAll(textures);
		status = frame.actors.size() + (frame.actors.size() == 1 ? " actor · " : " actors · ")
			+ frame.scenery.size() + (frame.scenery.size() == 1 ? " object" : " objects")
			+ (pending > 0 ? " · Loading nearby models" : "")
			+ (!scene.terrain.recorded() ? "\n" + ReplayRenderer.NO_GROUND : scene.terrain.sampled ? "\n" + ReplayRenderer.PARTIAL_GROUND : "")
			+ (models.lastProblem().isEmpty() ? "" : "\n" + models.lastProblem());
		return frame;
	}

	private void beginGroup(int limit)
	{
		models.beginTick(limit);
		copies = limit;
		firstCopy = true;
	}

	private void patch(FloatingFrame frame, int x, int y, boolean moved)
	{
		long key = Recording.Scene.block(x, y, plane);
		if (moved)
		{
			List<List<Recording.Scenery>> tracks = scene.nearby.get(key);
			if (tracks != null)
			{
				nearby.addAll(tracks);
			}
		}
		if (!scene.terrain.recorded())
		{
			return;
		}
		ReplayFloor patch = floor.get(key);
		if (patch == null)
		{
			if (patches == 0 || (patches < 3 && System.nanoTime() >= deadline))
			{
				pending++;
				return;
			}
			patches--;
			patch = new ReplayFloor(scene.terrain, x * ReplayFloor.SIZE, y * ReplayFloor.SIZE, plane);
			if (floor.size() >= 64)
			{
				floor.remove(floor.keySet().iterator().next());
			}
			floor.put(key, patch);
		}
		patch.textures.forEach(this::texture);
		frame.floor.add(patch);
	}

	private void actors(Recording recording, double time, Recording.Sample origin, FloatingFrame frame)
	{
		List<ActorAt> visible = new ArrayList<>();
		for (Recording.Actor actor : scene.actors.values())
		{
			Recording.Sample sample = actor.sample(time);
			if (sample == null || sample.plane != plane)
			{
				continue;
			}
			double dx = sample.x - origin.x, dy = sample.y - origin.y;
			if (Math.abs(dx) <= 24 && Math.abs(dy) <= 24)
			{
				visible.add(new ActorAt(actor, sample, actor.id.equals("player") ? -1 : dx * dx + dy * dy));
			}
		}
		visible.sort(Comparator.comparingDouble(at -> at.distance));
		int count = Math.min(MAX_ACTORS, visible.size());
		// Always prioritise the player. Rotate through the surrounding actors so slower
		// machines still advance every animation within the client-thread time budget.
		for (int i = 0; i < count && faces < 100_000; i++)
		{
			ActorAt at = visible.get(i == 0 ? 0 : 1 + (cursor + i - 1) % (count - 1));
			Recording.Sample sample = at.sample;
			Recording.Appearance appearance = recording.appearance(at.actor.id, time);
			int npc = models.npcId(at.actor, sample, appearance);
			Animation action = ReplayObject.load(client, sample.animation);
			Model base = models.actor(appearance, npc, action);
			if (base == null)
			{
				continue;
			}
			Animation pose = ReplayObject.load(client, sample.pose);
			ReplayMesh mesh = mesh(at.actor, base, action, ReplayObject.frameAt(action, sample.frame, time - sample.frameStart),
				pose, ReplayObject.frameAt(pose, 0, time - sample.poseStart),
				npc < 0 ? 128 : models.npcWidth(npc), npc < 0 ? 128 : models.npcHeight(npc));
			if (mesh != null)
			{
				frame.actors.add(new FloatingFrame.Instance(mesh, sample.x, sample.y,
					scene.height(sample.x, sample.y, plane), sample.orientation));
			}
		}
		cursor = count <= 1 ? 0 : (cursor + 1) % (count - 1);
	}

	private void scenery(double time, FloatingFrame frame)
	{
		for (List<Recording.Scenery> track : nearby)
		{
			if (frame.scenery.size() >= MAX_OBJECTS || faces > 225_000)
			{
				break;
			}
			Recording.Scenery object = Recording.at(track, time);
			if (object == null || !object.present)
			{
				continue;
			}
			Model base = models.scenery(object);
			if (base == null)
			{
				continue;
			}
			Definitions.ObjectDef def = models.definition(object.id);
			Animation animation = def == null ? null : ReplayObject.load(client, def.animation);
			ReplayMesh mesh = mesh(animation == null ? base : object, base, animation, ReplayObject.frameAt(animation, 0, time - object.animationStart), null, 0, 128, 128);
			if (mesh != null)
			{
				double x = object.centreX(def), y = object.centreY(def);
				frame.scenery.add(new FloatingFrame.Instance(mesh, x, y, scene.height(x, y, plane), 0));
			}
		}
	}

	private ReplayMesh mesh(Object key, Model base, Animation action, int frame, Animation movement, int step, int width, int height)
	{
		Pose cached = meshes.get(key);
		if (cached != null && cached.base != base)
		{
			// The actor changed equipment or transformed. Don't reuse the old geometry.
			bytes -= meshes.remove(key).mesh.bytes;
			cached = null;
		}
		if (cached == null || !cached.matches(action, frame, movement, step))
		{
			boolean timeLeft = System.nanoTime() < deadline;
			if (cached == null ? copies > 0 && (timeLeft || firstCopy) : timeLeft)
			{
				if (cached == null)
				{
					copies--;
					firstCopy = false;
				}
				Model model = action == null && movement == null ? base : client.applyTransformations(base, action, frame, movement, step);
				if (model != null)
				{
					// Copy the native scratch model before doing any more animation or texture work.
					ReplayMesh mesh = new ReplayMesh(model, width, height, cached == null ? null : cached.mesh);
					bytes += mesh.bytes - (cached == null ? 0 : cached.mesh.bytes);
					cached = new Pose(base, action, frame, movement, step, mesh);
					meshes.put(key, cached);
					while (bytes > MESH_BUDGET || meshes.size() > 1024)
					{
						bytes -= meshes.remove(meshes.keySet().iterator().next()).mesh.bytes;
					}
				}
			}
			else
			{
				pending++;
			}
		}
		if (cached == null)
		{
			return null;
		}
		cached.mesh.textures(this::texture);
		faces += cached.mesh.faceCount();
		return cached.mesh;
	}

	private void texture(int id)
	{
		if (textures.containsKey(id) || textures.size() >= 128 || retry.getOrDefault(id, 0L) > System.nanoTime())
		{
			return;
		}
		TextureProvider provider = client.getTextureProvider();
		if (textureLoads == 0)
		{
			pending++;
			return;
		}
		textureLoads--;
		int[] pixels;
		try
		{
			pixels = provider == null ? null : provider.load(id);
		}
		catch (RuntimeException missing)
		{
			// A recording may refer to a texture the running game revision does not have.
			pixels = null;
		}
		int side = pixels == null ? 0 : (int) Math.sqrt(pixels.length);
		if (side > 0 && side <= 128 && side * side == pixels.length)
		{
			textures.put(id, new ReplayMesh.Texture(side, pixels.clone()));
			retry.remove(id);
		}
		else
		{
			retry.put(id, System.nanoTime() + 1_000_000_000L);
		}
	}

	private static final class ActorAt
	{
		final Recording.Actor actor;
		final Recording.Sample sample;
		final double distance;

		ActorAt(Recording.Actor actor, Recording.Sample sample, double distance)
		{
			this.actor = actor;
			this.sample = sample;
			this.distance = distance;
		}
	}

	private static final class Pose
	{
		final Model base;
		final Animation action, movement;
		final int frame, step;
		final ReplayMesh mesh;

		Pose(Model base, Animation action, int frame, Animation movement, int step, ReplayMesh mesh)
		{
			this.base = base;
			this.action = action;
			this.frame = frame;
			this.movement = movement;
			this.step = step;
			this.mesh = mesh;
		}

		boolean matches(Animation action, int frame, Animation movement, int step)
		{
			return this.action == action && this.frame == frame && this.movement == movement && this.step == step;
		}
	}
}
