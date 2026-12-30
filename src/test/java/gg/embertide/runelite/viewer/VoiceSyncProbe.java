package gg.embertide.runelite.viewer;

import java.io.IOException;
import java.util.function.BiConsumer;
import net.runelite.client.util.Filepath;
import static org.junit.Assert.assertEquals;

/** Scan every output frame so even a marker far from its expected position is measured. */
public final class VoiceSyncProbe
{
	private VoiceSyncProbe() {}

	public static void scan(Filepath file, int seconds, BiConsumer<Integer, Double> marker) throws IOException
	{
		Recording recording = new RecordingReader(TestJson.GSON).read(file);
		assertEquals(seconds, recording.duration, .0001);
		byte[] pcm = new byte[VoiceTrack.RATE * 2];
		for (int second = 0; second < seconds; second++)
		{
			recording.voice.render(pcm, VoiceTrack.RATE, second * VoiceTrack.RATE, 1);
			for (int i = 0; i < pcm.length; i += 2)
			{
				int id = (pcm[i] & 255) | (pcm[i + 1] & 255) << 8;
				if (id != 0) marker.accept(id, second + i / (2.0 * VoiceTrack.RATE));
			}
		}
	}
}
