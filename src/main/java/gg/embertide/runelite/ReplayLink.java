package gg.embertide.runelite;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.regex.Pattern;

// All four forms end in the viewing token. Only guests need a recording ID.
@lombok.AllArgsConstructor
final class ReplayLink {
	static final String TOKEN = "[\\w-]{32,128}";
	private static final String PREFIX = ClipShare.SITE + "/r/";
	private static final Pattern VIEW = Pattern.compile(Pattern.quote(ClipShare.SITE)
		+ "/(?:r/s|watch/\\?share=|r/[gp]([\\w-]{21}[AQgw])"
		+ "|replay/([a-f0-9-]{36})(?:\\?poster=[a-z0-9]{1,8}\\.[\\w-]{16}\\.[\\w-]{64,512})?#claim=)(" + TOKEN + ")");

	final String id, token;

	static String share(String token) { return PREFIX + "s" + token; }

	static String guest(String id, String token, boolean poster) {
		var uuid = UUID.fromString(id);
		byte[] bytes = ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array();
		return PREFIX + (poster ? "p" : "g") + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) + token;
	}

	static ReplayLink read(String url) {
		var match = VIEW.matcher(url);
		if (!match.matches()) return null;
		String id = match.group(2);
		if (match.group(1) != null) {
			var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(match.group(1)));
			id = new UUID(bytes.getLong(), bytes.getLong()).toString();
		}
		return new ReplayLink(id, match.group(3));
	}

	static String savePage(String url, String key) {
		if (key == null) return url;
		var link = read(url);
		return link == null || link.id == null ? url
			: ClipShare.SITE + "/replay/" + link.id + "#claim=" + link.token + "&key=" + key;
	}
}
