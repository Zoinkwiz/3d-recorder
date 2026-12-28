package gg.embertide.runelite;

import com.google.gson.Gson;
import gg.embertide.runelite.EmbertidePlugin.SavedFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import java.util.List;
import net.runelite.client.util.Filepath;

final class RecordingPin {
	static final String FILE = "pinned-recording.json";
	private volatile SavedFile current;

	boolean matches(String name) {
		SavedFile pin = current;
		return pin != null && pin.name.equals(name);
	}

	boolean matches(SavedFile file) { return matches(current, file); }

	static boolean matches(SavedFile pin, SavedFile file) {
		return pin != null && pin.name.equals(file.name)
			&& (file.path == null || pin.path == null || pin.path.equals(file.path));
	}

	boolean matches(Filepath where, String name) {
		SavedFile pin = current;
		return pin != null && pin.name.equals(name) && where != null
			&& (pin.path == null || pin.path.equals(where.joinSegment(name)));
	}

	SavedFile promote(List<SavedFile> display) {
		SavedFile pin = current;
		if (pin == null) return null;
		SavedFile existing = null;
		for (int i = display.size() - 1; i >= 0; i--) {
			var file = display.get(i);
			if (matches(pin, file)) {
				existing = display.remove(i);
				break;
			}
		}
		display.add(existing != null ? existing : pin);
		return pin;
	}

	private static boolean valid(Filepath folder, SavedFile pin) {
		if (pin == null || pin.name == null || pin.title == null || pin.title.isBlank()
			|| pin.title.length() > 512 || !Double.isFinite(pin.seconds) || pin.seconds < 0) { return false; }
		String name = pin.name;
		if (!(name.endsWith(MccrFileRecorder.EXTENSION) || name.endsWith(".embertide") || name.endsWith(".mccr"))
			|| name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) return false;
		if (pin.path == null) {
			var where = RecordingFolders.resolve(folder, pin.subfolder);
			if (where == null) return false;
			pin.at(where.joinSegment(name));
		}
		return pin.path.isFile();
	}

	synchronized void read(Filepath folder, Gson gson) throws IOException {
		current = null;
		var file = folder.joinSegment(FILE);
		if (!file.isFile() || file.size() > 8192) return;
		try (InputStream in = file.openInputStream()) {
			SavedFile pin = gson.fromJson(new String(in.readNBytes(8192), StandardCharsets.UTF_8), SavedFile.class);
			if (valid(folder, pin)) current = pin;
		}
	}

	synchronized void save(Filepath folder, Gson gson, SavedFile next) throws IOException {
		if (next != null && !valid(folder, next)) throw new IOException("Recording unavailable");
		var draft = folder.joinSegment(FILE + ".draft");
		try (OutputStream out = draft.openOutputStream()) {
			boolean temporary = next != null && RecordingFolders.EXTERNAL.equals(next.subfolder);
			out.write(gson.toJson(temporary ? null : next).getBytes(StandardCharsets.UTF_8));
		}
		draft.moveTo(folder.joinSegment(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		current = next;
	}

	synchronized void deleted(Filepath file) {
		if (current != null && file.equals(current.path)) current = null;
	}
}
