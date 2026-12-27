package gg.embertide.runelite;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;

/** Java Sound discovery runs on the microphone workers. Looking up a mixer never opens its line. */
final class MicrophoneInputs implements Microphone.Input
{
	private static final DataLine.Info TARGET = new DataLine.Info(TargetDataLine.class, Microphone.FORMAT);
	private final Supplier<Mixer.Info[]> inventory;
	private final Function<Mixer.Info, Mixer> mixer;

	MicrophoneInputs()
	{
		this(AudioSystem::getMixerInfo, AudioSystem::getMixer);
	}

	MicrophoneInputs(Supplier<Mixer.Info[]> inventory, Function<Mixer.Info, Mixer> mixer)
	{
		this.inventory = inventory;
		this.mixer = mixer;
	}

	@Override
	public TargetDataLine line() throws LineUnavailableException
	{
		return AudioSystem.getTargetDataLine(Microphone.FORMAT);
	}

	// Java Sound provides descriptors, not persistent hardware IDs. Keep the label
	// available offline and use all four fields, never the current mixer index.
	private static String id(Mixer.Info info)
	{
		String details = info.getVendor() + "\0" + info.getDescription() + "\0" + info.getVersion();
		return info.getName() + "|" + Base64.getUrlEncoder().withoutPadding()
			.encodeToString(details.getBytes(StandardCharsets.UTF_8));
	}

	static String label(String id)
	{
		int separator = id.lastIndexOf('|');
		return separator < 0 ? id : id.substring(0, separator);
	}

	@Override
	public Map<String, Microphone.Input> devices()
	{
		Map<String, Microphone.Input> result = new LinkedHashMap<>();
		Set<String> seen = new HashSet<>();
		for (Mixer.Info info : inventory.get())
		{
			try
			{
				Mixer device = mixer.apply(info);
				if (!device.isLineSupported(TARGET)) { continue; }
				String id = id(info);
				// Indistinguishable descriptors cannot be selected safely by name.
				if (!seen.add(id)) { result.remove(id); continue; }
				result.put(id, () -> (TargetDataLine) device.getLine(TARGET));
			}
			catch (IllegalArgumentException e)
			{
				// A hot-plugged mixer can disappear between enumeration and lookup.
			}
		}
		return result;
	}

	@Override
	public String nameOf(TargetDataLine line)
	{
		// Providers need not expose a system-default line through a named mixer.
		try
		{
			for (Mixer.Info info : inventory.get())
			{
				for (Line target : mixer.apply(info).getTargetLines())
				{
					if (target == line) { return info.getName(); }
				}
			}
		}
		catch (RuntimeException ignored) { /* A missing label must not interrupt capture. */ }
		return "";
	}
}
