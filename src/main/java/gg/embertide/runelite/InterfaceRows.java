package gg.embertide.runelite;

import com.google.gson.*;
import static gg.embertide.runelite.OsrsCapture.fields;
import static net.runelite.api.ChatMessageType.*;
import java.util.*;
import java.util.List;
import lombok.RequiredArgsConstructor;
import net.runelite.api.*;
import net.runelite.api.gameval.*;
import net.runelite.api.gameval.InventoryID;

final class InterfaceRows {
	static final String INVENTORY = "osrs.inventory", EQUIPMENT = "osrs.equipment", PRAYERS = RowTypes.PRAYERS;
	static final String SPELLBOOK = "osrs.spellbook", LAYOUT = "osrs.interface", CHATBOX = "osrs.chatbox";

	private static final Set<ChatMessageType> GAME = EnumSet.of(GAMEMESSAGE, SPAM, ENGINE,
		WELCOME, LEVELUPMESSAGE, DIDYOUKNOW);
	private static final Set<ChatMessageType> NPC = EnumSet.of(NPC_SAY, DIALOG, MESBOX);
	private static final Set<ChatMessageType> EXAMINE = EnumSet.of(ITEM_EXAMINE, NPC_EXAMINE, OBJECT_EXAMINE);

	@RequiredArgsConstructor
	static final class Row {
		final String type;
		final JsonObject payload;
	}
	private final Map<String, String> previous = new HashMap<>();
	private int panel;

	private void delta(List<Row> rows, String type, JsonObject payload) {
		// The capture adds a dimension to emitted objects. Compare their original contents.
		var state = payload.toString();
		if (!state.equals(previous.put(type, state))) rows.add(new Row(type, payload));
	}

	boolean tabChanged(Client client) {
		return previous.containsKey(LAYOUT) && client.getVarcIntValue(VarClientID.TOPLEVEL_PANEL) != panel;
	}

	List<Row> changed(Client client) {
		List<Row> rows = new ArrayList<>();
		delta(rows, INVENTORY, fields("items", items(client.getItemContainer(InventoryID.INV), 28)));
		delta(rows, EQUIPMENT, fields("slots", items(client.getItemContainer(InventoryID.WORN), 14)));
		var active = new JsonArray();
		for (var prayer : Prayer.values()) {
			if (client.isPrayerActive(prayer)) active.add(prayer.name().toLowerCase(Locale.ROOT));
		}
		delta(rows, PRAYERS, fields("active", active, "quick", client.getVarbitValue(VarbitID.QUICKPRAYER_ACTIVE) == 1));
		delta(rows, SPELLBOOK, fields("book", client.getVarbitValue(VarbitID.SPELLBOOK)));
		panel = client.getVarcIntValue(VarClientID.TOPLEVEL_PANEL);
		delta(rows, LAYOUT, fields("resizable", client.isResized(),
			"stones", client.getVarbitValue(VarbitID.RESIZABLE_STONE_ARRANGEMENT),
			"panel", panel, "minimap_zoom", Math.round(client.getMinimapZoom()*100)/100.0));
		return rows;
	}

	static JsonObject chatLine(ChatMessageType type, String name, String message, boolean own, boolean ownChatOn) {
		if (message == null || message.isEmpty()) return null;
		String kind;
		if (GAME.contains(type)) kind = "game";
		else if (NPC.contains(type)) kind = "npc";
		else if (EXAMINE.contains(type)) kind = "examine";
		else if (type == PUBLICCHAT && own && ownChatOn) kind = "own";
		else return null;
		return fields("kind", kind, "type", type.name().toLowerCase(Locale.ROOT),
			"name", "npc".equals(kind) && name != null && !name.isEmpty() ? name : null, "text", message);
	}

	private static JsonArray items(ItemContainer container, int size) {
		var out = new JsonArray();
		Item[] items = container == null ? new Item[0] : container.getItems();
		for (int slot = 0; slot < size; slot++) {
			Item item = slot < items.length ? items[slot] : null;
			out.add(item == null || item.getId() < 0 ? RowNumbers.ints(-1, 0) : RowNumbers.ints(item.getId(), item.getQuantity()));
		}
		return out;
	}
}
