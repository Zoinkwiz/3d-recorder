package gg.embertide.runelite.viewer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** Local mono PCM. Missing chunks and time spent with the mic off take no space. */
final class VoiceTrack
{
	static final int RATE = 16_000;
	private static final int MAX_CHUNK = RATE / 10 * 2;
	private static final int MAX_BYTES = 64 * 1024 * 1024;
	private final List<Chunk> chunks = new ArrayList<>();
	private int bytes;

	private static final class Chunk implements Recording.Timed
	{
		final int start;
		final byte[] data;

		Chunk(int start, byte[] data)
		{
			this.start = start;
			this.data = data;
		}

		@Override public double time() { return start / (double) RATE; }
	}

	boolean empty() { return chunks.isEmpty(); }

	/** Discard damaged audio without losing the rest of the replay. */
	void add(JsonObject payload, double elapsed)
	{
		if (chunks.size() >= 72_000 || bytes >= MAX_BYTES) return;
		JsonElement start = payload.get("start_s"), samples = payload.get("pcm16le");
		if (start == null || !start.isJsonPrimitive() || !start.getAsJsonPrimitive().isNumber()
			|| samples == null || !samples.isJsonPrimitive() || !samples.getAsJsonPrimitive().isString()) return;
		double time = start.getAsDouble();
		// A positive recording adjustment places samples ahead of the tick that wrote the packet.
		JsonElement shift = payload.get("timing_ms");
		double delay = shift != null && shift.isJsonPrimitive() && shift.getAsJsonPrimitive().isNumber()
			? shift.getAsDouble() / 1000 : 0;
		if (!Double.isFinite(delay) || Math.abs(delay) > 1 || !Double.isFinite(time) || time < 0
			|| time > elapsed + Math.max(0, delay) + .001) return;
		int frame = (int) Math.round(time * RATE);
		if (!empty() && frame <= chunks.get(chunks.size() - 1).start) return;
		String text = samples.getAsString();
		if (text.length() > (MAX_CHUNK + 2) / 3 * 4) return;
		try
		{
			byte[] pcm = Base64.getDecoder().decode(text);
			if (pcm.length == 0 || pcm.length > MAX_CHUNK || pcm.length % 2 != 0 || pcm.length > MAX_BYTES - bytes) return;
			chunks.add(new Chunk(frame, pcm));
			bytes += pcm.length;
		}
		catch (IllegalArgumentException invalidBase64) { /* Skip this chunk. */ }
	}

	/** Copy a short output buffer, starting at a fractional source frame. Speed also controls pitch. */
	void render(byte[] target, int frames, double frame, double speed)
	{
		render(target, frames, frame, speed, false);
	}

	void render(byte[] target, int frames, double frame, double speed, boolean interpolate)
	{
		int index = Recording.floor(chunks, frame / RATE);
		Chunk next = index + 1 < chunks.size() ? chunks.get(index + 1) : null;
		Chunk current = index >= 0 ? chunks.get(index) : null;
		for (int i = 0; i < frames * 2; i += 2, frame += speed)
		{
			while (next != null && next.start <= frame)
			{
				current = next;
				index++;
				next = index + 1 < chunks.size() ? chunks.get(index + 1) : null;
			}
			int at = current == null ? -1 : ((int) frame - current.start) * 2;
			if (at >= 0 && at < current.data.length)
			{
				byte[] pcm = current.data;
				int value = sample(pcm, at);
				if (interpolate && frame != (int) frame)
				{
					// Blend adjacent samples, including at packet boundaries. Preserve gaps.
					int following = next != null && next.start == (int) frame + 1 ? sample(next.data, 0)
						: at + 3 < pcm.length ? sample(pcm, at + 2) : value;
					value += (int) Math.round((following - value) * (frame - (int) frame));
				}
				target[i] = (byte) value;
				target[i + 1] = (byte) (value >> 8);
			}
			else
			{
				target[i] = target[i + 1] = 0;
			}
		}
	}

	private static int sample(byte[] pcm, int at)
	{
		return (pcm[at] & 255) | (pcm[at + 1] << 8);
	}
}
