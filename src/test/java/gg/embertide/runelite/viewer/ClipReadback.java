package gg.embertide.runelite.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Exercise the actual replay reader, including its resource limits and opening scene. */
public final class ClipReadback
{
	private ClipReadback() {}

	public static void check(byte[] bytes, double duration) throws IOException
	{
		Recording clip = new RecordingReader(TestJson.GSON).read(new ByteArrayInputStream(bytes));
		assertEquals(duration, clip.duration, 0.001);
		assertNotNull(clip.sceneAt(0).origin(0));
		assertNotNull(clip.sceneAt(duration).origin(duration));
	}
}
