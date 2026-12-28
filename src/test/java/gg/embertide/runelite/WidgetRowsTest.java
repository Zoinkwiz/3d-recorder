package gg.embertide.runelite;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.google.gson.JsonObject;
import java.util.*;
import java.util.function.Function;
import net.runelite.api.Client;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import org.junit.Test;

public class WidgetRowsTest {
	private final Client client = mock(Client.class);
	private final Widget widget = mock(Widget.class);
	private final WidgetRows capture = new WidgetRows();

	private List<JsonObject> read() {
		return capture.changed(client, Function.identity(), Function.identity());
	}

	private JsonObject change() {
		var rows = read();
		assertEquals(1, rows.size());
		return rows.get(0).getAsJsonArray("c").get(0).getAsJsonObject();
	}

	@Test
	public void changingOneVectorKeepsTheNextFieldsAlignedAndHiddenValuesAreDeferred() {
		when(client.getTopLevelInterfaceId()).thenReturn(161);
		when(client.getWidget(161, 0)).thenReturn(widget);
		when(widget.getType()).thenReturn(WidgetType.MODEL);
		when(widget.getItemId()).thenReturn(12);
		when(widget.getItemQuantity()).thenReturn(7);
		when(widget.getModelId()).thenReturn(56);
		when(widget.getModelType()).thenReturn(2);
		when(widget.getRotationZ()).thenReturn(90);
		var model = read().get(1).getAsJsonArray("c").get(0).getAsJsonObject();
		assertEquals("[12,7,0]", model.get("item").toString());
		assertEquals("[56,2]", model.get("model").toString());
		assertEquals("[0,0,90]", model.get("rot").toString());
		assertTrue(read().isEmpty());

		when(widget.getRelativeX()).thenReturn(16);
		when(widget.getItemId()).thenReturn(-1);
		when(widget.getRotationX()).thenReturn(30);
		var update = change();
		assertEquals("[16,0,0,0]", update.get("at").toString());
		assertEquals("[-1,0,0]", update.get("item").toString());
		assertFalse(update.has("model"));
		assertEquals("[30,0,90]", update.get("rot").toString());

		when(widget.isHidden()).thenReturn(true);
		when(widget.getModelId()).thenReturn(42);
		assertEquals("{\"k\":0,\"hidden\":true}", change().toString());
		assertTrue(read().isEmpty());
		when(widget.isHidden()).thenReturn(false);
		assertEquals("[42,2]", change().get("model").toString());
		when(widget.getType()).thenReturn(WidgetType.GRAPHIC);
		when(widget.getSpriteId()).thenReturn(72);
		var replacement = change();
		assertEquals(WidgetType.GRAPHIC, replacement.get("type").getAsInt());
		assertEquals(72, replacement.get("sprite").getAsInt());
		assertTrue(replacement.has("at"));
		assertFalse(replacement.has("model"));
		assertTrue(read().isEmpty());
	}

	@Test
	public void wholeGroupMetadataOnlyAppearsOnceAndPagesKeepTheirDimension() {
		for (int size : new int[]{0, 1, 256, 257, 512, 513}) {
			var first = new JsonObject();
			first.addProperty("group", 161);
			first.addProperty("whole", true);
			first.addProperty("dimension", "osrs:test");
			var components = new ArrayList<JsonObject>();
			for (int i = 0; i < size; i++) {
				var c = new JsonObject();
				c.addProperty("k", i);
				components.add(c);
			}
			var rows = new ArrayList<JsonObject>();
			WidgetRows.pages(first, components, rows::add);
			assertEquals(Math.max(1, (size + 255)/256), rows.size());
			int seen = 0;
			for (int i = 0; i < rows.size(); i++) {
				var row = rows.get(i);
				assertEquals(161, row.get("group").getAsInt());
				assertEquals("osrs:test", row.get("dimension").getAsString());
				assertEquals(i == 0, row.has("whole"));
				assertEquals(i + 1 < rows.size(), row.has("more"));
				assertEquals(size > 0, row.has("c"));
				if (size == 0) continue;
				assertTrue(row.getAsJsonArray("c").size() <= WidgetRows.PER_ROW);
				for (var entry : row.getAsJsonArray("c")) {
					assertEquals(seen++, entry.getAsJsonObject().get("k").getAsInt());
				}
			}
			assertEquals(size, seen);
		}
	}
}
