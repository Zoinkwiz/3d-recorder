package gg.embertide.runelite.viewer;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReplayObjectTest
{
	@Test
	public void objectTransformsUseThreeByteIdsAndAnOptionalFallback()
	{
		Definitions.ObjectDef normal = Definitions.object(new byte[]{
			97, 0, 1, -1, -1, 1, -1, -1, -1, 1, 2, 3, 5, 1, 0, 42, 0});
		assertTrue(normal.impostors);
		assertArrayEquals(new int[]{42}, normal.models);
		Definitions.ObjectDef fallback = Definitions.object(new byte[]{
			98, 0, 1, -1, -1, 1, 2, 3, 0, 4, 5, 6, 7, 1, 0, 1, 0, 2, 0});
		assertTrue(fallback.impostors);
		assertArrayEquals(new int[]{65538}, fallback.models);
		assertThrows(IllegalArgumentException.class, () -> Definitions.object(new byte[]{97, 0, 1, -1, -1, 0, 1, 2}));
		assertThrows(IllegalArgumentException.class, () -> Definitions.object(new byte[]{98, 0, 1, -1, -1, 0, 0}));
	}

	@Test
	public void everyModelFormatReadsConsecutiveColourAndTextureMappings()
	{
		byte[] data = {40, 1, 0, 1, 0, 2, 41, 1, 0, 3, 0, 4, 40, 1, 0, 5, -1, -1, 0};
		for (var definition : List.of(Definitions.object(data), Definitions.npc(data),
			Definitions.item(data), Definitions.kit(data), Definitions.spot(data)))
		{
			assertArrayEquals(new short[]{5}, definition.recolorFrom);
			assertArrayEquals(new short[]{-1}, definition.recolorTo);
			assertArrayEquals(new short[]{3}, definition.retextureFrom);
			assertArrayEquals(new short[]{4}, definition.retextureTo);
		}
		assertThrows(IllegalArgumentException.class, () -> Definitions.item(new byte[]{41, 1, 0, 1, 0}));
		assertThrows(IllegalArgumentException.class, () -> Definitions.kit(new byte[]{40, 0, 42, 0, 1, 0}));
	}

	@Test
	public void modelListsMayContainWideIdsWithOrWithoutTypes()
	{
		var object = Definitions.object(new byte[]{6, 2, 0, 1, 0, 3, 10, 0, 2, 0, 4, 22, 0});
		assertArrayEquals(new int[]{65539, 131076}, object.models);
		assertArrayEquals(new int[]{10, 22}, object.types);
		assertArrayEquals(object.models, Definitions.npc(new byte[]{61, 2, 0, 1, 0, 3, 0, 2, 0, 4, 0}).models);
		assertArrayEquals(object.models, Definitions.kit(new byte[]{5, 2, 0, 1, 0, 3, 0, 2, 0, 4, 0}).models);
		assertThrows(IllegalArgumentException.class, () -> Definitions.object(new byte[]{6, 1, 0, 1, 0, 3, 0}));
	}

	private static String object(double time, String scope, int variant)
	{
		return "{'type':'osrs.object','elapsed_s':" + time + ",'payload':{'scope':'" + scope
			+ "','objects':[{'id':57028,'x':10,'y':10" + (variant < 0 ? "" : ",'impostor_id':" + variant) + "}]}}";
	}

	@Test
	public void replacementsShareOneTrackAndNeverBackdateLaterLooks() throws Exception
	{
		Recording recording = ReplayActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,0,-1,-1,0,-1,-1]]}}",
			object(.2, "baseline", 57064), object(.6, "despawned", -1), object(.6, "spawned", 57065),
			object(1.2, "despawned", -1), object(1.2, "baseline", 57066), object(1.8, "despawned", -1));
		Recording.Scene scene = recording.sceneAt(0);
		assertEquals(1, scene.objects.size());
		List<Recording.Scenery> track = scene.objects.values().iterator().next();
		assertFalse(Recording.at(track, 1.8).present);
		assertEquals(57066, Recording.at(track, 1.2).id);
		assertEquals(57065, Recording.at(track, .6).id);
		assertEquals(57064, Recording.at(track, 0).id);
	}
}
