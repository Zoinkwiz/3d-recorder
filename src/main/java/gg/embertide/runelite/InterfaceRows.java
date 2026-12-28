package gg.embertide.runelite;

import com.google.gson.*;
import java.util.*;
import java.util.List;
import lombok.RequiredArgsConstructor;
import net.runelite.api.*;
import net.runelite.api.gameval.*;
import net.runelite.api.gameval.InventoryID;

final class InterfaceRows {
	static final String INVENTORY = "osrs.inventory", EQUIPMENT = "osrs.equipment", PRAYERS = RowTypes.PRAYERS;
	static final String SPELLBOOK = "osrs.spellbook", LAYOUT = "osrs.interface", CHATBOX = "osrs.chatbox";

	private static final Set<ChatMessageType> GAME = EnumSet.of(ChatMessageType.GAMEMESSAGE, ChatMessageType.SPAM, ChatMessageType.ENGINE,
		ChatMessageType.WELCOME, ChatMessageType.LEVELUPMESSAGE, ChatMessageType.DIDYOUKNOW);
	private static final Set<ChatMessageType> NPC = EnumSet.of(ChatMessageType.NPC_SAY, ChatMessageType.DIALOG, ChatMessageType.MESBOX);
	private static final Set<ChatMessageType> EXAMINE = EnumSet.of(ChatMessageType.ITEM_EXAMINE, ChatMessageType.NPC_EXAMINE, ChatMessageType.OBJECT_EXAMINE);

	@RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
	static final class Row {
		final String type;
		final JsonObject payload;
	}
	private String inventory, equipment, prayers, layout;
	private int spellbook = Integer.MIN_VALUE, panel;

	boolean tabChanged(Client client) {
		return layout != null && client.getVarcIntValue(VarClientID.TOPLEVEL_PANEL) != panel;
	}

	List<Row> changed(Client client) {
		List<Row> rows = new ArrayList<>();
		JsonArray items = items(client.getItemContainer(InventoryID.INV), 28);
		if (!Objects.equals(items.toString(), inventory)) {
			inventory = items.toString();
			var payload = new JsonObject();
			payload.add("items", items);
			rows.add(new Row(INVENTORY, payload));
		}
		JsonArray worn = items(client.getItemContainer(InventoryID.WORN), 14);
		if (!Objects.equals(worn.toString(), equipment)) {
			equipment = worn.toString();
			var payload = new JsonObject();
			payload.add("slots", worn);
			rows.add(new Row(EQUIPMENT, payload));
		}
		var active = new JsonArray();
		for (var prayer : Prayer.values()) {
			if (client.isPrayerActive(prayer)) active.add(prayer.name().toLowerCase(Locale.ROOT));
		}
		boolean quick = client.getVarbitValue(VarbitID.QUICKPRAYER_ACTIVE) == 1;
		String prayerState = active + "|" + quick;
		if (!prayerState.equals(prayers)) {
			prayers = prayerState;
			var payload = new JsonObject();
			payload.add("active", active);
			payload.addProperty("quick", quick);
			rows.add(new Row(PRAYERS, payload));
		}
		int book = client.getVarbitValue(VarbitID.SPELLBOOK);
		if (book != spellbook) {
			spellbook = book;
			var payload = new JsonObject();
			payload.addProperty("book", book);
			rows.add(new Row(SPELLBOOK, payload));
		}
		var shape = new JsonObject();
		shape.addProperty("resizable", client.isResized());
		shape.addProperty("stones", client.getVarbitValue(VarbitID.RESIZABLE_STONE_ARRANGEMENT));
		panel = client.getVarcIntValue(VarClientID.TOPLEVEL_PANEL);
		shape.addProperty("panel", panel);
		shape.addProperty("minimap_zoom", Math.round(client.getMinimapZoom()*100)/100.0);
		if (!shape.toString().equals(layout)) {
			layout = shape.toString();
			rows.add(new Row(LAYOUT, shape));
		}
		return rows;
	}

	static JsonObject chatLine(ChatMessageType type, String name, String message, boolean own, boolean ownChatOn) {
		String kind;
		if (GAME.contains(type)) { kind = "game"; } else if (NPC.contains(type)) { kind = "npc"; } else if (EXAMINE.contains(type)) { kind = "examine"; } else if (type == ChatMessageType.PUBLICCHAT && own && ownChatOn) { kind = "own"; } else { return null; }
		if (message == null || message.isEmpty()) return null;
		var line = new JsonObject();
		line.addProperty("kind", kind);
		line.addProperty("type", type.name().toLowerCase(Locale.ROOT));
		if ("npc".equals(kind) && name != null && !name.isEmpty()) line.addProperty("name", name);
		line.addProperty("text", message);
		return line;
	}

	private static JsonArray items(ItemContainer container, int size) {
		var out = new JsonArray();
		Item[] items = container == null ? new Item[0] : container.getItems();
		for (int slot = 0; slot < size; slot++) {
			Item item = slot < items.length ? items[slot] : null;
			var pair = new JsonArray();
			pair.add(item == null || item.getId() < 0 ? -1 : item.getId());
			pair.add(item == null || item.getId() < 0 ? 0 : item.getQuantity());
			out.add(pair);
		}
		return out;
	}
}
