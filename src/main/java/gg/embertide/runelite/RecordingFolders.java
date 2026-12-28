package gg.embertide.runelite;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import net.runelite.client.util.Filepath;

// Remember relative directories only. An external folder grant lasts for this session.
final class RecordingFolders {
	private static final String SETTING = "recording-folder.txt";
	static final String EXTERNAL = "/";
	private final Filepath root;
	private volatile Filepath destination;

	RecordingFolders(Filepath root) {
		this.root = root;
		destination = root;
	}

	Filepath current() { return destination; }

	void restore() throws IOException {
		var setting = root.joinSegment(SETTING);
		if (!setting.isFile()) return;
		try (InputStream in = setting.openInputStream()) {
			byte[] bytes = in.readNBytes(4097);
			if (bytes.length > 4096) throw new IOException("Invalid recording folder.");
			Filepath saved = resolve(root, new String(bytes, StandardCharsets.UTF_8));
			if (saved == null || !saved.isDirectory()) throw new IOException("Recording folder unavailable.");
			destination = saved;
		}
	}

	static Filepath resolve(Filepath root, String relative) {
		if (relative == null || relative.isEmpty()) return root;
		if (relative.length() > 4096 || relative.contains("\\") || relative.contains(":")) return null;
		Filepath at = root;
		for (var part : relative.split("/", -1)) {
			if (part.isEmpty() || part.equals(".") || part.equals("..")) return null;
			at = at.joinSegment(part);
		}
		return at;
	}

	static String relative(Filepath root, Filepath directory) {
		if (root.equals(directory)) return null;
		if (directory == null || !directory.startsWith(root)) return EXTERNAL;
		String local = directory.toString().substring(root.toString().length() + 1).replace('\\', '/');
		return directory.equals(resolve(root, local)) ? local : EXTERNAL;
	}

	synchronized void select(Filepath selected) throws IOException {
		if (!selected.isDirectory()) throw new IOException("Choose an existing folder.");
		Filepath probe = selected.createTempFile("recorder-", ".tmp");
		probe.delete();
		String relative = relative(root, selected);
		if (!EXTERNAL.equals(relative)) {
			byte[] choice = (relative == null ? "" : relative).getBytes(StandardCharsets.UTF_8);
			if (choice.length > 4096) throw new IOException("Recording folder path too long.");
			var draft = root.joinSegment(SETTING + ".draft");
			draft.write(choice);
			draft.moveTo(root.joinSegment(SETTING), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		}
		destination = selected;
	}
}
