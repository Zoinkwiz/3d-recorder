package gg.embertide.runelite;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import lombok.AllArgsConstructor;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.util.Filepath;

/** Opt-in replies for accepted requests. Neither correlation IDs nor pending replies go to disk. */
final class PluginClipResults
{
	private static final long FILE_LIFETIME = TimeUnit.SECONDS.toNanos(60);

	@AllArgsConstructor
	static final class Request
	{
		final String id;
		final long generation;
		final long fileGeneration;
	}

	@AllArgsConstructor
	private static final class Saved
	{
		final String clipId;
		final List<Request> requests;
	}

	private final Executor client;
	private final BooleanSupplier allowed;
	private final BooleanSupplier filesAllowed;
	private final BooleanSupplier background;
	private final LongSupplier nanos;
	private final Consumer<PluginMessage> post;
	/** Save and upload callbacks run on different workers. Keep only the latest files awaiting an upload. */
	private final Map<String, Saved> pending = new LinkedHashMap<>();
	private volatile long generation;
	private volatile long fileGeneration;

	PluginClipResults(Executor client, BooleanSupplier allowed, BooleanSupplier filesAllowed,
		BooleanSupplier background, LongSupplier nanos, Consumer<PluginMessage> post)
	{
		this.client = client;
		this.allowed = allowed;
		this.filesAllowed = filesAllowed;
		this.background = background;
		this.nanos = nanos;
		this.post = post;
	}

	void listen(ClipTriggers.Trigger trigger, Object id, boolean includeFile)
	{
		long current = generation;
		long files = fileGeneration;
		if (id instanceof String && ((String) id).matches("[A-Za-z0-9._:-]{1,64}") && allowed.getAsBoolean())
		{
			trigger.requests.add(new Request((String) id, current, includeFile && filesAllowed.getAsBoolean() ? files : -1));
		}
	}

	/** Changing raw access alone leaves ordinary upload notifications active. */
	synchronized void revokeFiles()
	{
		fileGeneration++;
	}

	/** Revoking either permission also invalidates in-progress saves and already queued replies. */
	synchronized void clear()
	{
		generation++;
		pending.clear();
	}

	void saveFailed(ClipTriggers.Trigger trigger)
	{
		for (Request request : trigger.requests)
		{
			send(request, Map.of("requestId", request.id, "status", "saveFailed"));
		}
	}

	synchronized void saved(ClipTriggers.Trigger trigger, String name, String clipId, Filepath file)
	{
		if (trigger.requests.isEmpty() || !allowed.getAsBoolean()) { return; }
		for (Request request : trigger.requests)
		{
			if (request.generation != generation) { continue; }
			pending.putIfAbsent(name, new Saved(clipId, trigger.requests));
			send(request, Map.of("requestId", request.id, "status", "saved", "clipId", clipId, "fileName", name),
				request.fileGeneration == fileGeneration ? file : null);
		}
		while (pending.size() > ClipLinks.KEPT) { pending.remove(pending.keySet().iterator().next()); }
	}

	synchronized void uploaded(String name, ClipShare.Link link)
	{
		Saved saved = pending.remove(name);
		if (saved == null) { return; }
		// Only the viewer URL. The guest owner key and upload credentials stay private.
		for (Request request : saved.requests)
		{
			send(request, Map.of("requestId", request.id, "status", "uploaded", "clipId", saved.clipId,
				"recordingId", link.recordingId, "url", link.url, "expiresAt", link.expiresAt));
		}
	}

	synchronized void uploadStopped(String name, boolean cancelled)
	{
		// A failed attempt can be retried. Cancelling ends the request.
		Saved saved = cancelled ? pending.remove(name) : pending.get(name);
		if (saved == null) { return; }
		for (Request request : saved.requests)
		{
			send(request, Map.of("requestId", request.id, "status", cancelled ? "uploadCancelled" : "uploadFailed",
				"clipId", saved.clipId));
		}
	}

	private void send(Request request, Map<String, Object> data)
	{
		send(request, data, null);
	}

	private void send(Request request, Map<String, Object> data, Filepath file)
	{
		client.execute(() ->
		{
			if (request.generation == generation && allowed.getAsBoolean())
			{
				Map<String, Object> result = data;
				if (file != null && request.fileGeneration == fileGeneration && filesAllowed.getAsBoolean())
				{
					long issued = nanos.getAsLong();
					Map<String, Object> withFile = new HashMap<>(data);
					withFile.put("openFile", (Callable<InputStream>) () -> open(request, file, issued));
					result = Map.copyOf(withFile);
				}
				post.accept(new PluginMessage("3d-recorder", "clipResult", result));
			}
		});
	}

	private void checkAccess(Request request, long issued) throws IOException
	{
		if (request.generation != generation || request.fileGeneration != fileGeneration
			|| nanos.getAsLong() - issued >= FILE_LIFETIME || !allowed.getAsBoolean() || !filesAllowed.getAsBoolean())
		{
			throw new IOException("Access to this clip has ended.");
		}
		if (!background.getAsBoolean()) { throw new IOException("Read clips on a background thread."); }
	}

	/** No path argument, no writable handle, and no disk access on the event thread. */
	private InputStream open(Request request, Filepath file, long issued) throws IOException
	{
		checkAccess(request, issued);
		InputStream source;
		try { source = file.openInputStream(); }
		catch (IOException | RuntimeException e) { throw new IOException("Could not open the saved clip."); }
		return new InputStream()
		{
			@Override
			public int read() throws IOException
			{
				checkAccess(request, issued);
				return source.read();
			}

			@Override
			public int read(byte[] bytes, int offset, int length) throws IOException
			{
				checkAccess(request, issued);
				return source.read(bytes, offset, length);
			}

			@Override
			public void close() throws IOException { source.close(); }
		};
	}
}
