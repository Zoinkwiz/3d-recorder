package gg.embertide.runelite;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;
import javax.sound.sampled.*;

final class MicrophoneInputs implements Microphone.Input {
	private static final DataLine.Info TARGET = new DataLine.Info(TargetDataLine.class, Microphone.FORMAT);
	private final Supplier<Mixer.Info[]> inventory;
	private final Function<Mixer.Info, Mixer> mixer;

	MicrophoneInputs() { this(AudioSystem::getMixerInfo, AudioSystem::getMixer); }

	MicrophoneInputs(Supplier<Mixer.Info[]> inventory, Function<Mixer.Info, Mixer> mixer) {
		this.inventory = inventory;
		this.mixer = mixer;
	}

	@Override
	public TargetDataLine line() throws LineUnavailableException {
		return AudioSystem.getTargetDataLine(Microphone.FORMAT);
	}

	private static String id(Mixer.Info info) {
		var details = info.getVendor() + "\0" + info.getDescription() + "\0" + info.getVersion();
		return info.getName() + "|" + Base64.getUrlEncoder().withoutPadding()
			.encodeToString(details.getBytes(StandardCharsets.UTF_8));
	}

	static String label(String id) {
		int separator = id.lastIndexOf('|');
		return separator < 0 ? id : id.substring(0, separator);
	}

	@Override
	public Map<String, Microphone.Input> devices() {
		Map<String, Microphone.Input> result = new LinkedHashMap<>();
		Set<String> seen = new HashSet<>();
		for (var info : inventory.get()) {
			try {
				Mixer device = mixer.apply(info);
				if (!device.isLineSupported(TARGET)) continue;
				String id = id(info);

				if (!seen.add(id)) { result.remove(id); continue; }
				result.put(id, () -> (TargetDataLine) device.getLine(TARGET));
			} catch (IllegalArgumentException e) {
			}
		}
		return result;
	}

	@Override
	public String nameOf(TargetDataLine line) {
		try {
			for (var info : inventory.get()) {
				for (var target : mixer.apply(info).getTargetLines()) {
					if (target == line) return info.getName();
				}
			}
		} catch (RuntimeException ignored) { /* A missing label must not interrupt capture. */ }
		return "";
	}
}
