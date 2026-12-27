package gg.embertide.runelite;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.StandardCopyOption;
import net.runelite.client.util.Filepath;

/** Mixer descriptors can include personal names. Keep the choice on this machine, outside synced settings. */
final class MicrophoneChoice
{
	static final String FILE = "microphone.input";
	private volatile String error = "";
	private volatile boolean blocked;

	boolean blocked() { return blocked; }
	String error() { return error; }

	synchronized void read(Filepath folder, Microphone mic)
	{
		try
		{
			Filepath file = folder.joinSegment(FILE);
			if (!file.isFile()) { return; }
			try (DataInputStream in = new DataInputStream(file.openInputStream()))
			{
				String id = in.readUTF();
				if (in.read() != -1) { throw new IOException("Unexpected device data"); }
				mic.select(id);
			}
		}
		catch (IOException | RuntimeException e)
		{
			// Require an explicit choice instead of silently recording from a different input.
			error = "Choose a mic to continue";
			blocked = true;
		}
	}

	void select(Microphone mic, String id)
	{
		mic.select(id);
		blocked = false;
		error = "";
	}

	synchronized void save(Filepath folder, Microphone mic)
	{
		try
		{
			// Read the latest selection inside the write lock, even when tasks run out of order.
			Filepath draft = folder.joinSegment(FILE + ".draft");
			try (DataOutputStream out = new DataOutputStream(draft.openOutputStream()))
			{
				out.writeUTF(mic.selected());
			}
			draft.moveTo(folder.joinSegment(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			error = "";
		}
		catch (IOException | RuntimeException e) { error = "Mic choice not saved"; }
	}
}
