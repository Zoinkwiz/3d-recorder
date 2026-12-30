package gg.embertide.runelite.viewer;

import java.util.*;
import com.google.gson.Gson;

final class ViewerData {
	private static final ResourceBundle ART = ResourceBundle.getBundle("gg.embertide.runelite.viewer.art", Locale.ROOT);
	private static final Gson JSON = new Gson();

	static <T> T read(String key, Class<T> type) { return JSON.fromJson(ART.getString(key), type); }
}
