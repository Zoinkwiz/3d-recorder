package gg.embertide.runelite.viewer;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import net.runelite.api.Client;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

public class SeekFrameTest
{
	private final AtomicReference<Runnable> task = new AtomicReference<>();
	private final FloatingOverlay overlay = new FloatingOverlay(() -> new Dimension(800, 600), mock(Viewer.class));
	private final FloatingPlayer player = new FloatingPlayer(mock(Client.class), overlay, next -> assertTrue(task.compareAndSet(null, next)));
	private final PlaybackClock clock = new PlaybackClock();
	private final Recording recording;

	public SeekFrameTest() throws Exception
	{
		recording = ReplayActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',3200,3200,0,0,0,-1,-1,0,-1,-1]]}}",
			"{'type':'mccr.scene','elapsed_s':120,'payload':{}}",
			"{'type':'osrs.poses','elapsed_s':120,'payload':{'poses':[['player',3201,3200,0,0,0,-1,-1,0,-1,-1]]}}");
		clock.load(recording.duration, 0);
	}

	private int[] pixels()
	{
		BufferedImage image = new BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		g.translate(overlay.getBounds().x, overlay.getBounds().y);
		overlay.render(g);
		g.dispose();
		return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
	}

	@Test
	public void completedOldFrameCannotAppearAfterSeeking()
	{
		player.draw(recording, clock);
		clock.seek(120, 0);
		player.draw(recording, clock);
		int[] waiting = pixels();
		task.getAndSet(null).run();
		assertArrayEquals(waiting, pixels());
		player.draw(recording, clock);
		task.getAndSet(null).run();
		assertFalse(Arrays.equals(waiting, pixels()));
	}

	@Test
	public void returningToSamePositionAfterMultipleSeeksStillPaints()
	{
		player.draw(recording, clock);
		clock.seek(120, 0);
		player.draw(recording, clock);
		clock.seek(0, 0);
		player.draw(recording, clock);
		int[] waiting = pixels();
		task.getAndSet(null).run();
		player.draw(recording, clock);
		assertNotNull(task.get());
		task.getAndSet(null).run();
		assertFalse(Arrays.equals(waiting, pixels()));
	}

	@Test
	public void normalPlaybackAndSameTimeSeekDoNotStarveSlowFrames()
	{
		clock.play(true, 0);
		player.draw(recording, clock);
		clock.tick(40_000_000L);
		clock.seek(clock.time(), 40_000_000L);
		player.draw(recording, clock);
		int[] waiting = pixels();
		task.getAndSet(null).run();
		assertFalse(Arrays.equals(waiting, pixels()));
	}
}
