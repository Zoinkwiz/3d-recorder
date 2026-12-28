package gg.embertide.runelite;

import com.google.gson.*;
import java.util.*;
import java.util.Collection;
import java.util.List;
import java.util.function.*;
import net.runelite.api.*;
import net.runelite.api.clan.*;
import net.runelite.api.widgets.*;
import static net.runelite.api.gameval.InterfaceID.*;
import static gg.embertide.runelite.RowNumbers.ints;
import static gg.embertide.runelite.OsrsCapture.fields;

// Filter sensitive widgets before capturing a delta.
final class WidgetRows {
	static final String TYPE = "osrs.widgets";
	static final int PER_ROW = 256, ROWS_PER_TICK = 24, MAX_STATIC = 1500, MAX_DYNAMIC = 2500, MAX_TEXT = 160, MAX_GROUPS = 96;
	private static final int OLD_DISPLAYNAME = 589;
	private static final Set<Integer> SECRET = Set.of(BANKPIN_KEYPAD, BANKPIN_SETTINGS, WELCOME_SCREEN,
		DISPLAYNAME_MENU, OLD_DISPLAYNAME, TUTORIAL_DISPLAYNAME, BUGREPORT, REPORTABUSE);
	private static final Set<Integer> OPEN_ONLY = Set.of(CHATBOX, PM_CHAT);
	private static final Set<Integer> NO_TEXT = new HashSet<>(List.of(FRIENDS, IGNORE, CHATCHANNEL_CURRENT,
		CHATCHANNEL_SETUP, SIDE_CHANNELS, SIDE_CHANNELS_LARGE, TRADEMAIN, TRADECONFIRM,
		TRADESIDE, CASTLEWARS_TRADE, GROUPING, HISCORES, GIM_RAFFLE,
		GIM_SIDEPANEL, GIM_LIMITED_SIDEPANEL, GIM_LEAVING, GIM_CREATION_SIDEPANEL,
		GIM_SETTINGS, GIM_OPTIONS, TOB_PARTYDETAILS, TOB_PARTYLIST, TOB_HUD,
		TOB_SCOREBOARD, TOA_PARTYLIST, TOA_LOBBY, TOA_PARTYDETAILS, TOA_HUD,
		TOA_SCOREBOARD, TOA_RAID_SUMMARY, RAIDS_LOBBY_PARTYLIST, RAIDS_LOBBY_PARTYDETAILS,
		RAIDS_SIDEPANEL, RAIDS_OVERLAY, BARBASSAULT_OVER_RECRUIT_PLAYER_NAMES,
		BARBASSAULT_PLAYERSTAT, SOUL_WARS_LOBBY, SOUL_WARS_CLAN_GAMES, DEADMAN_TOURNAMENT_VIEWER,
		DEADMAN_SPECTATOR, BR_TOURNAMENT_VIEWER, BR_LOBBYOVERLAY, CLAN_CUP_HUD));

	static {
		for (int g = CLANS_BANNED; g <= CLANS_PERMISSIONS; g++) NO_TEXT.add(g);
		for (int g = CLANWARS_HUD; g <= CLANWARS_VIEW; g++) NO_TEXT.add(g);
		for (int g = PVP_ARENA_LEGACYDUEL_OPTIONS; g <= PVP_ARENA_1V1_INFO; g++) NO_TEXT.add(g);
	}

	// The field order only depends on type. Changes of type start a fresh component.
	private static final class Comp {
		final int[] values = new int[20];
		int type, stamp;
		String raw;
	}

	// Reuse storage until a component changes. Allocate JSON only for actual deltas.
	private static final class Delta {
		Comp next = new Comp(), old;
		JsonObject row;
		int id, slot;

		JsonObject data() {
			if (row == null) row = key(id, false);
			return row;
		}

		// Advance every slot in a vector, even when an earlier value changed.
		boolean changed(int value, int initial) {
			next.values[slot] = value;
			int before = old == null ? initial : old.values[slot];
			slot++;
			return value != before;
		}

		void number(String key, int value, int initial) {
			if (changed(value, initial)) data().addProperty(key, value);
		}

		void flag(String key, boolean value) {
			if (changed(value ? 1 : 0, 0)) data().addProperty(key, value);
		}

		void triple(String key, int a, int b, int c, int initial) {
			if (changed(a, initial) | changed(b, 0) | changed(c, 0)) data().add(key, ints(a, b, c));
		}

		void read(Widget w) {
			int type = next.type;
			int x = w.getRelativeX(), y = w.getRelativeY(), width = w.getWidth(), height = w.getHeight();
			if ((changed(x, 0) | changed(y, 0) | changed(width, 0) | changed(height, 0)) || old == null) {
				data().add("at", ints(x, y, width, height));
			}
			boolean text = type == WidgetType.TEXT || type == WidgetType.IF1_TOOLTIP;
			boolean inventory = type == WidgetType.TEXT_INVENTORY;
			next.raw = text ? w.getText() : null;
			if (text || inventory || type == WidgetType.RECTANGLE || type == WidgetType.LINE) number("color", w.getTextColor(), 0);
			number("alpha", w.getOpacity(), 0);
			if (type == WidgetType.RECTANGLE) flag("filled", w.isFilled());
			if (text || inventory) {
				number("font", w.getFontId(), -1);
				if (text) triple("align", w.getXTextAlignment(), w.getYTextAlignment(), w.getLineHeight(), 0);
				flag("shadow", w.getTextShadowed());
			}
			if (type == WidgetType.GRAPHIC) {
				number("sprite", w.getSpriteId(), -1);
				flag("tile", w.getSpriteTiling());
				int h = w.isFlippedHorizontally() ? 1 : 0, v = w.isFlippedVertically() ? 1 : 0;
				if (changed(h, 0) | changed(v, 0)) data().add("flip", ints(h, v));
			}
			if (type == WidgetType.GRAPHIC || type == WidgetType.MODEL || inventory) {
				int item = w.getItemId();
				triple("item", item, item < 0 ? 0 : w.getItemQuantity(), item < 0 ? 0 : w.getItemQuantityMode(), -1);
			}
			if (type == WidgetType.MODEL) {
				int model = w.getModelId(), kind = w.getModelType();
				if (changed(model, -1) | changed(kind, 0)) data().add("model", ints(model, kind));
				number("anim", w.getAnimationId(), -1);
				number("zoom", w.getModelZoom(), 0);
				triple("rot", w.getRotationX(), w.getRotationY(), w.getRotationZ(), 0);
			}
			if (type == WidgetType.LAYER) {
				int sx = w.getScrollX(), sy = w.getScrollY();
				if ((changed(sx, 0) | changed(sy, 0)) || old == null && (w.getScrollWidth() > width || w.getScrollHeight() > height)) {
					data().add("scroll", ints(sx, sy));
				}
			}
		}
	}

	private static final class Group {
		int parent, mode;
		final Map<Integer, Comp> comps = new HashMap<>();
	}

	private final Map<Integer, Group> groups = new HashMap<>();
	private final Set<Integer> behind = new LinkedHashSet<>();
	private final Map<Integer, Comp> changes = new HashMap<>();
	private Delta delta = new Delta();
	private Map<String, String> names;
	private int stamp;
	private int[] canvas;

	void reset() {
		canvas = null;
		// Keep the IDs so clips spanning the reset also see groups that closed.
		groups.replaceAll((id, group) -> null);
	}

	List<JsonObject> close() {
		List<JsonObject> rows = new ArrayList<>();
		closeMissing(Set.of(), rows);
		canvas = null;
		behind.clear();
		changes.clear();
		delta = new Delta();
		names = null;
		return rows;
	}

	private void closeMissing(Set<Integer> open, List<JsonObject> rows) {
		for (var g : new ArrayList<>(groups.keySet())) {
			if (open.contains(g)) continue;
			groups.remove(g);
			rows.add(fields("group", g, "closed", true));
		}
	}

	List<JsonObject> changed(Client client, Function<String, String> standIn, Function<String, String> known) {
		names = null;
		Map<Integer, int[]> open = new TreeMap<>();
		int top = client.getTopLevelInterfaceId();
		if (top >= 0) { open.put(top, new int[]{-1, 0}); }
		Iterable<WidgetNode> table = client.getComponentTable();
		if (table != null) {
			for (var node : table) {
				if (open.size() >= MAX_GROUPS) break;
				open.put(node.getId(), new int[]{(int) node.getHash(), node.getModalMode()});
			}
		}
		open.keySet().removeIf(g -> secret(g, open, 0));
		List<JsonObject> rows = new ArrayList<>();
		int[] screen = {client.getCanvasWidth(), client.getCanvasHeight(), client.isResized() ? 1 : 0};
		if (!Arrays.equals(screen, canvas)) {
			canvas = screen;
			rows.add(fields("canvas", ints(screen[0], screen[1]), "resizable", screen[2] == 1, "rel", true));
		}
		closeMissing(open.keySet(), rows);
		behind.retainAll(open.keySet());
		var order = new LinkedHashSet<>(behind);
		order.addAll(open.keySet());
		for (var g : order) {
			var at = open.get(g);
			var was = groups.get(g);
			boolean whole = was == null || was.parent != at[0] || was.mode != at[1];
			Group now = whole ? new Group() : was;
			List<JsonObject> found = new ArrayList<>();
			changes.clear();
			stamp++;
			boolean capped = !OPEN_ONLY.contains(g) && read(client, g, now.comps, found, whole, standIn, known);
			List<Integer> gone = new ArrayList<>();
			for (var e : now.comps.entrySet()) { if (e.getValue().stamp != stamp) { gone.add(e.getKey()); } }
			for (var id : gone) found.add(key(id, true));
			if (!whole && found.isEmpty()) { behind.remove(g); continue; }
			int need = Math.max(1, (found.size() + PER_ROW - 1)/PER_ROW);
			if (!rows.isEmpty() && rows.size() + need > ROWS_PER_TICK) { behind.add(g); continue; }
			behind.remove(g);
			now.parent = at[0];
			now.mode = at[1];
			now.comps.keySet().removeAll(gone);
			now.comps.putAll(changes);
			groups.put(g, now);
			var first = whole ? fields("group", g, "whole", true, "parent", at[0], "mode", at[1]) : fields("group", g);
			if (whole) {
				if (OPEN_ONLY.contains(g)) first.addProperty("withheld", true);
				if (NO_TEXT.contains(g)) first.addProperty("no_text", true);
				if (capped) first.addProperty("capped", true);
			}
			pages(first, found, rows::add);
		}
		return rows;
	}

	static void pages(JsonObject first, Collection<JsonObject> components, Consumer<JsonObject> emit) {
		var row = first;
		var list = new JsonArray();
		for (var component : components) {
			if (list.size() == PER_ROW) {
				row.add("c", list);
				row.addProperty("more", true);
				emit.accept(row);
				row = fields("group", first.get("group"), "dimension", first.get("dimension"));
				list = new JsonArray();
			}
			list.add(component);
		}
		if (list.size() > 0) row.add("c", list);
		emit.accept(row);
	}

	static boolean secretOpen(Client client) {
		if (SECRET.contains(client.getTopLevelInterfaceId())) return true;
		Iterable<WidgetNode> table = client.getComponentTable();
		if (table == null) return false;
		for (var node : table) { if (SECRET.contains(node.getId())) { return true; } }
		return false;
	}

	static boolean namesUnknownPlayers(int group) {
		return OPEN_ONLY.contains(group) || NO_TEXT.contains(group) || SECRET.contains(group);
	}

	private static boolean secret(int group, Map<Integer, int[]> open, int depth) {
		if (SECRET.contains(group)) return true;
		var at = open.get(group);
		int parent = at == null || at[0] < 0 ? -1 : at[0] >>> 16;
		return parent >= 0 && parent != group && depth < 16 && secret(parent, open, depth + 1);
	}

	private boolean read(Client client, int g, Map<Integer, Comp> was, List<JsonObject> found, boolean whole,
		Function<String, String> standIn, Function<String, String> known) {
		int dynamic = 0;
		for (int k = 0; k < MAX_STATIC; k++) {
			var w = client.getWidget(g, k);
			if (w == null) return false;
			int id = k << 12;
			compare(client, g, w, id, was.get(id), found, whole, false, standIn, known);
			var children = w.getDynamicChildren();
			if (children == null) continue;
			for (int d = 0; d < children.length && d < 4095; d++) {
				if (children[d] == null) continue;
				if (++dynamic > MAX_DYNAMIC) return true;
				compare(client, g, children[d], id | (d + 1), was.get(id | (d + 1)), found, whole, true, standIn, known);
			}
		}
		return true;
	}

	private void compare(Client client, int g, Widget w, int id, Comp old, List<JsonObject> found, boolean whole,
		boolean dynamic, Function<String, String> standIn, Function<String, String> known) {
		Delta d = delta;
		Comp next = d.next;
		next.stamp = stamp;
		next.type = w.getType();
		if (old != null) old.stamp = stamp;
		d.old = whole || old == null || old.type != next.type ? null : old;
		d.row = null;
		d.slot = 0;
		d.id = id;
		if (d.old == null) d.data().addProperty("type", next.type);
		int parent = dynamic ? -1 : w.getParentId();
		d.number("parent", parent >= 0 && parent >>> 16 == g ? parent & 0xffff : -1, -1);
		boolean hidden = w.isHidden();
		d.flag("hidden", hidden);
		if (hidden && d.old != null) {
			System.arraycopy(old.values, d.slot, next.values, d.slot, next.values.length - d.slot);
			next.raw = old.raw;
		} else {
			d.read(w);
			if (!NO_TEXT.contains(g) && next.raw != null && (d.old == null ? !next.raw.isEmpty() : !next.raw.equals(old.raw))) {
				d.data().addProperty("text", scrub(client, next.raw, standIn, known));
			}
		}
		if (d.row != null) found.add(d.row);
		if (d.row != null || old == null || !Objects.equals(next.raw, old.raw)) {
			changes.put(id, next);
			d.next = new Comp();
		}
	}

	private static JsonObject key(int id, boolean gone) {
		var e = new JsonObject();
		e.addProperty("k", id >>> 12);
		if ((id & 0xfff) != 0) e.addProperty("d", (id & 0xfff) - 1);
		if (gone) e.addProperty("gone", true);
		return e;
	}

	String scrub(Client client, String text, Function<String, String> standIn, Function<String, String> known) {
		String out = unname(client, text, standIn, known);
		return out.length() > MAX_TEXT ? out.substring(0, MAX_TEXT) : out;
	}

	String scrubLine(Client client, String text, Function<String, String> standIn, Function<String, String> known) {
		names = null;
		return unname(client, text, standIn, known);
	}

	private String unname(Client client, String text, Function<String, String> standIn, Function<String, String> known) {
		if (names == null) names = names(client, standIn, known);
		var out = new StringBuilder(text.length());
		String norm = normal(text);
		int i = 0;
		while (i < text.length()) {
			int end = -1;
			String to = null;
			if (!word(norm, i - 1) && word(norm, i)) {
				for (int j = Math.min(norm.length(), i + 12); j > i; j--) {
					if (word(norm, j) || !word(norm, j - 1)) continue;
					var hit = names.get(norm.substring(i, j));
					if (hit != null) { end = j; to = hit; break; }
				}
			}
			if (end < 0) { out.append(text.charAt(i++)); } else { out.append(to); i = end; }
		}
		return out.toString();
	}

	private static boolean word(String s, int i) {
		return i >= 0 && i < s.length() && Character.isLetterOrDigit(s.charAt(i));
	}

	private static String normal(String s) {
		char[] c = s.toCharArray();
		for (int i = 0; i < c.length; i++) c[i] = c[i] == '\u00a0' || c[i] == '_' || c[i] == '-' ? ' ' : Character.toLowerCase(c[i]);
		return new String(c);
	}

	private Map<String, String> names(Client client, Function<String, String> standIn, Function<String, String> known) {
		Map<String, String> out = new HashMap<>();
		List<String> social = new ArrayList<>();
		add(social, client.getFriendContainer());
		add(social, client.getIgnoreContainer());
		add(social, client.getFriendsChatManager());
		if (client.getFriendsChatManager() != null) social.add(client.getFriendsChatManager().getOwner());
		for (var channel : new ClanChannel[]{client.getClanChannel(), client.getGuestClanChannel(), client.getClanChannel(ClanID.GROUP_IRONMAN)}) {
			if (channel != null && channel.getMembers() != null) { for (var m : channel.getMembers()) { social.add(m.getName()); } }
		}
		for (var settings : new ClanSettings[]{client.getClanSettings(), client.getGuestClanSettings(), client.getClanSettings(ClanID.GROUP_IRONMAN)}) {
			if (settings != null && settings.getMembers() != null) { for (var m : settings.getMembers()) { social.add(m.getName()); } }
		}
		for (var name : social) {
			String to = name == null ? null : known.apply(name);
			put(out, name, to == null ? "" : to);
		}
		var view = client.getTopLevelWorldView();
		var me = client.getLocalPlayer();
		if (view != null) {
			for (var p : view.players()) { if (p != null && p != me && p.getName() != null) { put(out, p.getName(), standIn.apply(p.getName())); } }
		}
		put(out, me == null ? null : me.getName(), "You");
		return out;
	}

	private static void add(List<String> into, NameableContainer<? extends Nameable> container) {
		Nameable[] members = container == null ? null : container.getMembers();
		if (members == null) return;
		for (var n : members) {
			if (n == null) continue;
			into.add(n.getName());
			into.add(n.getPrevName());
		}
	}

	private static void put(Map<String, String> into, String name, String to) {
		if (name == null) return;
		String key = normal(net.runelite.client.util.Text.removeTags(name)).trim();
		if (!key.isEmpty() && key.length() <= 12) into.put(key, to);
	}
}
