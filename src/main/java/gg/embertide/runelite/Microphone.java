package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;

/** One input for every ongoing local recording. Only the client thread writes rows to the captures. */
final class Microphone
{
	static final int RATE = 16_000;
	static final int BYTES = 2 * RATE / 10; // 100 ms
	static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);
	private static final long SAMPLE_NS = 1_000_000_000L / RATE;
	private static final double FLOOR_DBFS = -96;

	enum Status { OFF, CONNECTING, OPENING, LISTENING, QUIET, RETRYING, UNAVAILABLE, DENIED }

	static final class Device
	{
		final String id;
		final String name;

		Device(String id, String name)
		{
			this.id = id;
			this.name = name;
		}

		@Override
		public String toString() { return name; }
	}

	static final class Block
	{
		final long start;
		private final byte[] pcm;

		Block(long start, byte[] pcm)
		{
			this.start = start;
			this.pcm = pcm;
		}

		int copyTo(byte[] destination, int offset)
		{
			System.arraycopy(pcm, 0, destination, offset, pcm.length);
			return pcm.length;
		}

		JsonObject forSession(MccrSession session)
		{
			return forSession(session, 0);
		}

		JsonObject forSession(MccrSession session, int timingMs)
		{
			return forSession(session, timingMs, false);
		}

		JsonObject forSession(MccrSession session, int timingMs, boolean rolling)
		{
			// A rolling checkpoint is not the beginning of a file. ClipWindow trims both ends at save time.
			long shift = timingMs * 1_000_000L;
			double offset = session.elapsed(start + shift);
			int skip = rolling ? 0 : Math.max(0, (int) Math.ceil(-session.elapsed(start + Math.min(0, shift)) * RATE));
			if (skip >= pcm.length / 2) { return null; }
			JsonObject payload = new JsonObject();
			if (timingMs != 0) { payload.addProperty("timing_ms", timingMs); }
			payload.addProperty("start_s", rolling ? offset : Math.max(0, offset + skip / (double) RATE));
			payload.addProperty("pcm16le", Base64.getEncoder().encodeToString(
				skip == 0 ? pcm : Arrays.copyOfRange(pcm, skip * 2, pcm.length)));
			return payload;
		}
	}

	interface Input
	{
		TargetDataLine line() throws LineUnavailableException;
		default Map<String, Input> devices() { return Map.of(); }
		default String nameOf(TargetDataLine line) { return ""; }
	}

	private final Input input;
	private final LongSupplier nanos;
	private final int stallPolls;
	private final long retryMillis;
	private final ArrayDeque<Block> ready = new ArrayDeque<>();
	private boolean worker, scanning, wanted;
	private volatile long generation;
	private volatile Status status = Status.OFF;
	private volatile double level = FLOOR_DBFS;
	private volatile String selected = "";
	private volatile List<Device> devices = List.of(new Device("", "System default"));

	Microphone(LongSupplier nanos)
	{
		this(nanos, new MicrophoneInputs());
	}

	Microphone(LongSupplier nanos, Input input)
	{
		this(nanos, input, 300, 2_000);
	}

	Microphone(LongSupplier nanos, Input input, int stallPolls, long retryMillis)
	{
		this.nanos = nanos;
		this.input = input;
		this.stallPolls = stallPolls;
		this.retryMillis = retryMillis;
	}

	boolean listening()
	{
		Status current = status;
		return current == Status.LISTENING || current == Status.QUIET;
	}

	boolean failed()
	{
		Status current = status;
		return current == Status.UNAVAILABLE || current == Status.DENIED || current == Status.RETRYING;
	}

	Status status() { return status; }
	double levelDbfs() { return level; }
	List<Device> devices() { return devices; }
	String selected() { return selected; }
	synchronized String selectedName() { return selected.isEmpty() ? devices.get(0).name : MicrophoneInputs.label(selected); }
	synchronized Block poll() { return ready.pollFirst(); }

	/** Only the inventory is read. Refreshing a picker must never open a microphone. */
	synchronized void refreshDevices()
	{
		if (scanning) { return; }
		scanning = true;
		startWorker(() -> {
			try { scan(); }
			catch (RuntimeException ignored) { /* Keep the last inventory if discovery fails. */ }
			finally { synchronized (this) { scanning = false; } }
		}, "Embertide microphone inventory");
	}

	private Map<String, Input> scan()
	{
		Map<String, Input> sources = input.devices();
		synchronized (this)
		{
			List<Device> discovered = new ArrayList<>();
			discovered.add(devices.get(0));
			for (String id : sources.keySet()) { discovered.add(new Device(id, MicrophoneInputs.label(id))); }
			devices = List.copyOf(discovered);
		}
		return sources;
	}

	private void defaultName(String name)
	{
		String label = name.isEmpty() ? "System default" : "System default (" + name + ")";
		if (label.equals(devices.get(0).name)) { return; }
		List<Device> updated = new ArrayList<>(devices);
		updated.set(0, new Device("", label));
		devices = List.copyOf(updated);
	}

	synchronized void select(String id)
	{
		String next = id == null ? "" : id;
		if (selected.equals(next)) { return; }
		selected = next;
		restart();
	}

	/** Stop drops queued samples immediately, including during a slow permission prompt. */
	synchronized void enable(boolean value)
	{
		if (wanted == value) { return; }
		wanted = value;
		restart();
	}

	private void restart()
	{
		generation++;
		ready.clear();
		level = FLOOR_DBFS;
		status = wanted ? Status.CONNECTING : Status.OFF;
		defaultName("");
		notifyAll();
		if (wanted && !worker)
		{
			worker = true;
			startWorker(this::run, "Embertide microphone");
		}
	}

	private static void startWorker(Runnable task, String name)
	{
		Thread thread = new Thread(task, name);
		thread.setDaemon(true);
		thread.start();
	}

	private void run()
	{
		long previous = -1;
		long delay = retryMillis;
		boolean started = false;
		while (true)
		{
			long current;
			String id;
			synchronized (this)
			{
				if (!wanted || status == Status.DENIED || status == Status.UNAVAILABLE)
				{
					worker = false;
					return;
				}
				current = generation;
				id = selected;
				status = Status.CONNECTING;
			}
			if (current != previous)
			{
				previous = current;
				started = false;
				delay = retryMillis;
			}

			Status failure = Status.RETRYING;
			boolean opening = false;
			try
			{
				// An explicit choice is never allowed to fall back to an unrelated input.
				Input source = id.isEmpty() ? input : scan().get(id);
				if (source != null && generation == current)
				{
					try (TargetDataLine line = source.line())
					{
						synchronized (this)
						{
							if (generation != current) { continue; }
							status = Status.OPENING;
						}
						opening = true;
						line.open(FORMAT, 4 * BYTES);
						if (generation != current) { continue; }
						line.start();
						if (generation != current) { continue; }
						started = true;
						String name = id.isEmpty() ? input.nameOf(line) : "";
						synchronized (this)
						{
							if (generation != current) { continue; }
							defaultName(name);
							status = Status.LISTENING;
						}
						delay = retryMillis;
						read(line, current);
					}
				}
			}
			catch (SecurityException e)
			{
				failure = Status.DENIED;
			}
			catch (LineUnavailableException | RuntimeException | InterruptedException e)
			{
				// Some drivers report permission refusal as a generic open error. A first
				// failed open needs a deliberate retry. Reconnect a previously working line.
				if (opening && !started) { failure = Status.UNAVAILABLE; }
			}

			synchronized (this)
			{
				if (generation != current) { continue; }
				level = FLOOR_DBFS;
				defaultName("");
				status = failure;
				if (failure == Status.RETRYING)
				{
					try { wait(delay); }
					catch (InterruptedException e) { status = Status.UNAVAILABLE; }
					delay = Math.min(30_000, delay * 2);
				}
			}
		}
	}

	private static int sample(byte[] pcm, int offset)
	{
		return (pcm[offset + 1] << 8) | (pcm[offset] & 255);
	}

	private static long energy(byte[] pcm, int start, int end)
	{
		long squares = 0;
		for (int i = start; i < end; i += 2)
		{
			int value = sample(pcm, i);
			squares += value * value;
		}
		return squares;
	}

	/** RMS across the most recent 100 ms of signed little-endian PCM. */
	static double dbfs(byte[] pcm)
	{
		long squares = energy(pcm, 0, pcm.length);
		if (squares == 0) { return FLOOR_DBFS; }
		return Math.max(FLOOR_DBFS, 10 * Math.log10(squares / (pcm.length / 2.0) / (32768.0 * 32768.0)));
	}

	/** Crossfade a one-frame clock adjustment over the quietest 2 ms of the packet.
	 * This keeps the timeline contiguous without inserting silence or an abrupt splice. */
	private static byte[] fitPacket(byte[] pcm)
	{
		int shift = pcm.length - BYTES;
		if (shift == 0) { return pcm; }
		final int frames = 32;
		int start = 2;
		long lowest = Long.MAX_VALUE;
		for (int i = 2; i + frames * 2 < Math.min(BYTES, pcm.length); i += frames * 2)
		{
			long power = energy(pcm, i - 2, i + frames * 2 + 2);
			if (power < lowest)
			{
				start = i;
				lowest = power;
				if (lowest == 0) { break; }
			}
		}
		byte[] adjusted = new byte[BYTES];
		System.arraycopy(pcm, 0, adjusted, 0, start);
		for (int frame = 0; frame < frames; frame++)
		{
			int at = start + frame * 2;
			int one = sample(pcm, at);
			int value = one + (sample(pcm, at + shift) - one) * (frame + 1) / frames;
			adjusted[at] = (byte) value;
			adjusted[at + 1] = (byte) (value >> 8);
		}
		int end = start + frames * 2;
		System.arraycopy(pcm, end + shift, adjusted, end, BYTES - end);
		return adjusted;
	}

	private void read(TargetDataLine line, long current) throws InterruptedException, LineUnavailableException
	{
		long next = 0;
		boolean anchored = false;
		byte[] pcm = null;
		int filled = 0;
		int idle = 0;
		while (generation == current)
		{
			if (!line.isOpen()) { throw new LineUnavailableException(); }
			int available = line.available() & ~1;
			if (available < 2)
			{
				// Do not block in a device read when muted, disconnected or stopping.
				if (++idle >= stallPolls) { throw new LineUnavailableException(); }
				Thread.sleep(10);
				continue;
			}
			idle = 0;
			// Account for the driver's backlog. A large gap means a real discontinuity.
			long measured = nanos.getAsLong() - (available / 2) * SAMPLE_NS;
			long drift = measured - next - (filled / 2) * SAMPLE_NS;
			if (!anchored || Math.abs(drift) > 30_000_000L)
			{
				next = measured;
				filled = 0;
				drift = 0;
				anchored = true;
			}
			// Follow small clock differences by consuming one more or fewer input
			// frames per 100 ms, up to 625 ppm. Leave sub-millisecond jitter alone.
			if (filled == 0)
			{
				int correction = drift < -1_000_000L ? 2 : drift > 1_000_000L ? -2 : 0;
				pcm = new byte[BYTES + correction];
			}
			int length = Math.min(available, pcm.length - filled);
			int read = line.read(pcm, filled, length);
			if (read <= 0 || read % 2 != 0) { throw new LineUnavailableException(); }
			filled += read;
			if (filled < pcm.length) { continue; }
			pcm = fitPacket(pcm);
			double measuredLevel = dbfs(pcm);
			synchronized (this)
			{
				if (generation != current) { return; }
				level = measuredLevel;
				status = measuredLevel < -60 ? Status.QUIET : Status.LISTENING;
				if (ready.size() == 10) { ready.removeFirst(); }
				ready.addLast(new Block(next, pcm));
			}
			next += (BYTES / 2) * SAMPLE_NS;
			filled = 0;
		}
	}
}
