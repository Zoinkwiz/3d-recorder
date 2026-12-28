package gg.embertide.runelite;

import com.google.gson.JsonArray;
import java.util.Random;
import net.runelite.api.*;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

public class GroundRowsTest
{
	@Test
	public void sceneColumnsPreserveSmallAndLargeDeltas()
	{
		var view = mock(WorldView.class);
		var scene = mock(Scene.class);
		var painted = mock(Tile.class);
		var shaped = mock(Tile.class);
		var paint = mock(SceneTilePaint.class);
		var model = mock(SceneTileModel.class);
		when(view.getScene()).thenReturn(scene);
		when(scene.getTiles()).thenReturn(new Tile[][][]{{{painted, shaped, null}}});
		when(view.getTileHeights()).thenReturn(new int[][][]{{{128, 0, 127, -2}, {0, 0}}});
		when(painted.getSceneTilePaint()).thenReturn(paint);
		when(paint.getSwColor()).thenReturn(256);
		when(paint.getSeColor()).thenReturn(128);
		when(paint.getNeColor()).thenReturn(383);
		when(paint.getNwColor()).thenReturn(127);
		when(paint.getTexture()).thenReturn(128);
		when(shaped.getSceneTileModel()).thenReturn(model);
		when(model.getShape()).thenReturn(2);
		when(model.getTriangleColorA()).thenReturn(new int[]{128, 0});
		when(model.getTriangleColorB()).thenReturn(new int[]{256});
		when(model.getTriangleColorC()).thenReturn(new int[]{0});

		var row = GroundRows.of(view, "test", 1, 3).get(0);
		assertEquals("[[[256,-128,127,-129,128],[-2,0,128,128,-128,-1],0]]", row.get("tiles").toString());
		assertEquals("[[128,-128,127,-129],[0,0]]", row.get("heights").toString());
	}

	@Test
	public void columnLengthsMatchGsonForPaintModelsAndEmptyTiles()
	{
		var column = new JsonArray();
		assertEquals(2, GroundRows.columnLength(column));
		int[] boundaries = {Integer.MIN_VALUE, -1000000000, -100, -10, -9, -1, 0, 9, 10, 99, 100, GroundRows.HIDDEN, Integer.MAX_VALUE};
		Random random = new Random(8113);
		for (int y = 0; y < GroundRows.SIZE; y++)
		{
			if (y % 4 == 0)
			{
				column.add(0);
			}
			else
			{
				var entry = new JsonArray();
				int size = y % 4 == 3 ? 2 + 4 * (1 + random.nextInt(6)) : 3 + y % 4;
				for (int i = 0; i < size; i++)
				{
					entry.add(i == 0 ? boundaries[y % boundaries.length] : random.nextInt());
				}
				column.add(entry);
			}
			assertEquals(column.toString().length(), GroundRows.columnLength(column));
		}
	}
}
