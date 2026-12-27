package gg.embertide.runelite;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import net.runelite.client.util.Filepath;

/** Only capture files move with the destination. Device state and credentials stay in the plugin directory. */
final class RecordingFolders
{
	private static final String SETTING = "recording-folder.txt";
	/** A user-picked location outside the plugin directory needs a fresh chooser grant on restart. */
	static final String EXTERNAL = "/";
	private final Filepath root;
	private volatile Filepath destination;

	RecordingFolders(Filepath root)
	{
		this.root = root;
		destination = root;
	}

	Filepath current() { return destination; }

	void restore() throws IOException
	{
		Filepath setting = root.joinSegment(SETTING);
		if (!setting.isFile()) return;
		try (InputStream in = setting.openInputStream())
		{
			byte[] bytes = in.readNBytes(4097);
			if (bytes.length > 4096) throw new IOException("Invalid recording folder.");
			Filepath saved = resolve(root, new String(bytes, StandardCharsets.UTF_8));
			if (saved == null || !saved.isDirectory()) throw new IOException("Recording folder unavailable.");
			destination = saved;
		}
	}

	/** null is the default for links and pins written before folder selection was available. */
	static Filepath resolve(Filepath root, String relative)
	{
		if (relative == null || relative.isEmpty()) return root;
		if (relative.length() > 4096 || relative.contains("\\") || relative.contains(":")) return null;
		Filepath at = root;
		for (String part : relative.split("/", -1))
		{
			if (part.isEmpty() || part.equals(".") || part.equals("..")) return null;
			at = at.joinSegment(part);
		}
		return at;
	}

	static String relative(Filepath root, Filepath directory)
	{
		if (root.equals(directory)) return null;
		if (directory == null || !directory.startsWith(root)) return EXTERNAL;
		String local = directory.toString().substring(root.toString().length() + 1).replace('\\', '/');
		return directory.equals(resolve(root, local)) ? local : EXTERNAL;
	}

	/** Run on the worker. Never switch to a location that cannot create a recording. */
	synchronized void select(Filepath selected) throws IOException
	{
		if (!selected.isDirectory()) throw new IOException("Choose an existing folder.");
		Filepath probe = selected.createTempFile("recorder-", ".tmp");
		probe.delete();
		String relative = relative(root, selected);
		if (!EXTERNAL.equals(relative))
		{
			byte[] choice = (relative == null ? "" : relative).getBytes(StandardCharsets.UTF_8);
			if (choice.length > 4096) throw new IOException("Recording folder path too long.");
			Filepath draft = root.joinSegment(SETTING + ".draft");
			draft.write(choice);
			draft.moveTo(root.joinSegment(SETTING), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		}
		destination = selected;
	}
}
