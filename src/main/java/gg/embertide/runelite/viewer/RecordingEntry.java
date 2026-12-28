package gg.embertide.runelite.viewer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import net.runelite.client.util.Filepath;

/** A searchable label. File identity always comes from the folder, never the header. */
final class RecordingEntry
{
	private static final Pattern GENERATED = Pattern.compile("^(?:mic-)?osrs-(\\d{8}-\\d{4})(?:-(.*))?$");
	private static final Pattern ID = Pattern.compile("(?i)-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$");
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuuMMdd-HHmm");
	private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("d MMM uuuu, HH:mm:ss", Locale.ENGLISH);

	final String name, title, date;
	final boolean clip;
	final Filepath file;
	final long bytes;
	final FileTime modified;
	private final String search;

	private RecordingEntry(Filepath file, String name, String title, String date, boolean clip)
	{
		this.file = file;
		long size = -1;
		FileTime time = null;
		try
		{
			size = file.size();
			time = file.getLastModifiedTime();
		}
		catch (IOException | RuntimeException ignored) { /* A missing size or timestamp disables deletion. */ }
		bytes = size;
		modified = time;
		this.name = name;
		this.title = title;
		this.date = date;
		this.clip = clip;
		search = (title + " " + date + " " + name).toLowerCase(Locale.ROOT);
	}

	boolean matches(String query)
	{
		return search.contains(query.toLowerCase(Locale.ROOT).strip());
	}

	static RecordingEntry read(Filepath file)
	{
		String name = file.getFileName();
		String stem = name.substring(0, name.lastIndexOf('.'));
		Matcher match = GENERATED.matcher(stem);
		boolean generated = match.matches();
		String label = generated ? ID.matcher(stem).replaceFirst("").replaceFirst("^(?:mic-)?osrs-\\d{8}-\\d{4}-?", "") : stem;
		// A manual clip ends in "-clip-clip-key". The second "clip" belongs to the reason.
		int marker = generated ? label.lastIndexOf("-clip-clip-key") : -1;
		if (generated && marker < 0) marker = label.indexOf("-clip-");
		boolean clip = generated && ("-" + label + "-").contains("-clip-");
		String account = marker > 0 ? label.substring(0, marker).replace('-', ' ') : "";
		if (generated) label = label.replace('-', ' ');
		String date = "";
		try
		{
			JsonObject header = header(file);
			if (header.has("started_at"))
			{
				date = DISPLAY.format(Instant.parse(header.get("started_at").getAsString()).atZone(ZoneId.systemDefault()));
			}
			if (header.has("clip") && header.get("clip").isJsonObject())
			{
				clip = true;
				JsonObject info = header.getAsJsonObject("clip");
				if (generated && info.has("title"))
				{
					String title = info.get("title").getAsString().replaceAll("\\p{Cntrl}", " ").strip();
					if ("Clip".equals(title) && info.has("reason") && "clip_key".equals(info.get("reason").getAsString()))
					{
						label = account.isBlank() ? "Manual clip" : account + " · Manual";
					}
					else if (!title.isBlank() && title.length() <= 160) label = title;
				}
			}
			if (generated && !clip && header.has("session"))
			{
				JsonObject session = header.getAsJsonObject("session");
				if (session.has("part") && session.get("part").getAsInt() > 0)
				{
					label = (label.isBlank() ? "" : label + " · ") + "Part " + session.get("part").getAsInt();
				}
			}
		}
		catch (IOException | RuntimeException unavailable)
		{
			// Older or damaged files remain selectable. The reader explains any errors on open.
		}
		if (date.isEmpty() && generated)
		{
			try { date = DISPLAY.format(LocalDateTime.parse(match.group(1), STAMP)); }
			catch (java.time.format.DateTimeParseException ignored) { /* Keep the original name below. */ }
		}
		if (label.isBlank()) label = stem;
		return new RecordingEntry(file, name, label, date, clip);
	}

	/** Read at most one short header per file on the viewer worker, without loading the replay. */
	private static JsonObject header(Filepath file) throws IOException
	{
		try (BufferedInputStream in = new BufferedInputStream(file.openInputStream()))
		{
			in.mark(2);
			boolean gzip = in.read() == 31 && in.read() == 139;
			in.reset();
			InputStream decoded = gzip ? new GZIPInputStream(in) : in;
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(decoded, StandardCharsets.UTF_8)))
			{
				StringBuilder line = new StringBuilder();
				int c;
				while ((c = reader.read()) >= 0 && c != '\n')
				{
					if (line.length() == 32768) throw new IOException("Large header");
					line.append((char) c);
				}
				String text = line.toString();
				RecordingReader.depth(text);
				return new JsonParser().parse(text).getAsJsonObject();
			}
		}
	}
}
