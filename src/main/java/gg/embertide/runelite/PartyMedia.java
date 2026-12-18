package gg.embertide.runelite;

import gg.embertide.runelite.viewer.PartyClip;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import net.runelite.client.util.Filepath;
import okhttp3.CacheControl;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Blocking operations, always on the plugin's network worker. Never follow a URL supplied in party chat. */
class PartyMedia
{
	private static final String UUID = "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}";
	private static final Pattern ARCHIVE = Pattern.compile("/embertide-studio/rec/(" + UUID + ")/" + UUID + "\\.mccr\\.gz");
	private final ClipShare guest;
	private final OkHttpClient downloads;

	PartyMedia(ClipShare guest, OkHttpClient client)
	{
		this.guest = guest;
		this.downloads = client.newBuilder().followRedirects(false).followSslRedirects(false)
			.cookieJar(CookieJar.NO_COOKIES).cache(null).callTimeout(45, TimeUnit.SECONDS).build();
	}

	static final class Upload
	{
		final ClipShare.Guest guest;
		final PartyClip clip;
		final String digest;
		final int size;

		Upload(ClipShare.Guest guest, PartyClip clip, byte[] bytes)
		{
			this.guest = guest;
			this.clip = clip;
			digest = ClipShare.hex(ClipShare.sha256(bytes));
			size = bytes.length;
		}
	}

	Upload upload(Filepath file, BooleanSupplier cancelled) throws IOException
	{
		if (!file.isFile() || file.size() > PartyClip.MAX_BYTES) throw new IOException("Clip unavailable or too large.");
		byte[] bytes;
		try (InputStream in = file.openInputStream())
		{
			bytes = PartyClip.scene(in);
		}
		PartyClip clip = new PartyClip(bytes);
		if (cancelled.getAsBoolean()) throw new IOException("Sharing cancelled.");
		return new Upload(guest.party(bytes), clip, bytes);
	}

	void remove(Upload upload) throws IOException
	{
		guest.remove(upload.guest.id, upload.guest.owner);
	}

	String grant(Upload upload) throws IOException
	{
		String url = guest.partyRead(upload.guest);
		if (!archive(url).encodedPathSegments().get(2).equals(upload.guest.id)) throw new IOException("Wrong recording.");
		return upload.size + "\n" + upload.digest + "\n" + url;
	}

	// The host is another player. Even a validly encrypted grant must not choose an arbitrary URL.
	static HttpUrl archive(String url) throws IOException
	{
		if (url.length() > 2048 || !url.startsWith("https://media.embertide.gg/")) throw new IOException("Invalid media origin.");
		HttpUrl parsed = HttpUrl.parse(url);
		if (parsed == null || !parsed.isHttps() || !parsed.host().equals("media.embertide.gg") || parsed.port() != 443
			|| parsed.fragment() != null || !ARCHIVE.matcher(parsed.encodedPath()).matches()
			|| parsed.querySize() != 3 || parsed.queryParameter("Signature") == null
			|| parsed.queryParameter("Key-Pair-Id") == null || parsed.queryParameter("Expires") == null)
		{
			throw new IOException("Invalid clip grant.");
		}
		return parsed;
	}

	PartyClip download(String grant) throws IOException
	{
		String[] fields = grant.split("\n", 3);
		if (fields.length != 3 || !fields[0].matches("[1-9][0-9]{0,7}") || !fields[1].matches("[0-9a-f]{64}"))
		{
			throw new IOException("Invalid clip grant.");
		}
		int size = Integer.parseInt(fields[0]);
		if (size > PartyClip.MAX_BYTES) throw new IOException("Clip exceeds 32 MiB.");
		Request request = new Request.Builder().url(archive(fields[2])).header("Accept-Encoding", "identity")
			.cacheControl(new CacheControl.Builder().noStore().build()).build();
		try (Response response = downloads.newCall(request).execute())
		{
			ResponseBody body = response.body();
			if (response.code() != 200 || body == null || (body.contentLength() >= 0 && body.contentLength() != size))
			{
				throw new IOException("Clip unavailable.");
			}
			byte[] bytes = body.byteStream().readNBytes(size + 1);
			if (bytes.length != size || !ClipShare.hex(ClipShare.sha256(bytes)).equals(fields[1]))
			{
				throw new IOException("Incomplete clip.");
			}
			return new PartyClip(bytes);
		}
	}
}
