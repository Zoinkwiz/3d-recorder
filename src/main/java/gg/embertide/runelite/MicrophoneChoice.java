package gg.embertide.runelite;

import java.io.*;
import java.nio.file.StandardCopyOption;
import net.runelite.client.util.Filepath;

final class MicrophoneChoice {
	static final String FILE = "microphone.input";
	private volatile String error = "";
	private volatile boolean blocked;

	boolean blocked() { return blocked; }
	String error() { return error; }

	synchronized void read(Filepath folder, Microphone mic) {
		try {
			var file = folder.joinSegment(FILE);
			if (!file.isFile()) return;
			try (DataInputStream in = new DataInputStream(file.openInputStream())) {
				String id = in.readUTF();
				if (in.read() != -1) throw new IOException("Unexpected device data");
				mic.select(id);
			}
		} catch (IOException | RuntimeException e) {
			error = "Choose a mic to continue";
			blocked = true;
		}
	}

	void select(Microphone mic, String id) {
		mic.select(id);
		blocked = false;
		error = "";
	}

	synchronized void save(Filepath folder, Microphone mic) {
		try {
			var draft = folder.joinSegment(FILE + ".draft");
			try (DataOutputStream out = new DataOutputStream(draft.openOutputStream())) {
				out.writeUTF(mic.selected());
			}
			draft.moveTo(folder.joinSegment(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			error = "";
		} catch (IOException | RuntimeException e) { error = "Mic choice not saved"; }
	}
}
