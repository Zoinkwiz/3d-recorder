package gg.embertide.runelite.viewer;

import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class FloatingOverlayTest
{
	private final Viewer viewer = mock(Viewer.class);
	private final Canvas source = new Canvas();
	private final Dimension canvas = new Dimension(1280, 720);
	private final FloatingOverlay overlay = new FloatingOverlay(() -> canvas, viewer);
	private final BufferedImage screen = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
	private int x, y, w, h;
	private long session;

	@Before
	public void open()
	{
		session = overlay.open();
		overlay.update(70, 3600, true);
		paint();
	}

	private void paint()
	{
		Graphics2D g = screen.createGraphics();
		g.translate(overlay.getBounds().x, overlay.getBounds().y);
		Dimension size = overlay.render(g);
		g.dispose();
		x = overlay.getBounds().x;
		y = overlay.getBounds().y;
		w = size.width;
		h = size.height;
	}

	private MouseEvent event(int type, int dx, int dy, int modifiers)
	{
		return new MouseEvent(source, type, 0, modifiers, x + dx, y + dy, 1, false,
			type == MouseEvent.MOUSE_DRAGGED ? 0 : MouseEvent.BUTTON1);
	}

	private void press(int dx, int dy)
	{
		assertTrue(overlay.mousePressed(event(MouseEvent.MOUSE_PRESSED, dx, dy, 0)).isConsumed());
	}

	private void release(int dx, int dy)
	{
		assertTrue(overlay.mouseReleased(event(MouseEvent.MOUSE_RELEASED, dx, dy, 0)).isConsumed());
		assertTrue(overlay.mouseClicked(event(MouseEvent.MOUSE_CLICKED, dx, dy, 0)).isConsumed());
	}

	private void drag(int dx, int dy, int modifiers)
	{
		assertTrue(overlay.mouseDragged(event(MouseEvent.MOUSE_DRAGGED, dx, dy, modifiers)).isConsumed());
	}

	private MouseWheelEvent wheel(int dx, int dy)
	{
		return overlay.mouseWheelMoved(new MouseWheelEvent(source, MouseEvent.MOUSE_WHEEL, 0, 0, x + dx, y + dy,
			0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 2));
	}

	@Test
	public void creatorModeHidesTheFrameAndHitsAndDoubleClickRestoresControls()
	{
		BufferedImage frame = new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB);
		ReplayRaster raster = new ReplayRaster();
		raster.reset(frame, 0, 0, 100, 0, 0, 900, 0x7a6331);
		ReplayHit hit = ReplayHit.read(0, new com.google.gson.JsonParser().parse("{'amount':15}").getAsJsonObject(), true);
		ReplayHit.Marker marker = new ReplayHit.Marker(hit, new FloatingFrame.Instance(null, 0, 0, 0, 0), 0, -1, null, 200, null, hit.end);
		marker.project(raster);
		assertFalse(overlay.hits());
		overlay.display(session, frame, "", List.of(marker), null, 0);
		paint();
		int base = frame.getRGB(0, 0);
		assertEquals(base, screen.getRGB(x + w / 2, y + 26 + (h - 58) / 2));
		overlay.appearance(false, true);
		assertTrue(overlay.hits());
		paint();
		assertNotEquals(base, screen.getRGB(x + w / 2, y + 26 + (h - 58) / 2));
		int sceneTop = y + 26;
		overlay.appearance(true, true);
		assertFalse(overlay.hits());
		paint();
		assertEquals(sceneTop, y);
		assertEquals(w * 9 / 16, h);
		for (int i = 0; i < w; i += 5)
		{
			for (int j = 0; j < h; j += 5) assertEquals(base, screen.getRGB(x + i, y + j));
		}
		press(w - 14, 10);
		overlay.mouseReleased(event(MouseEvent.MOUSE_RELEASED, w - 14, 10, 0));
		verifyNoInteractions(viewer);
		overlay.mouseClicked(new MouseEvent(source, MouseEvent.MOUSE_CLICKED, 0, 0, x + w - 14, y + 10, 2, false, MouseEvent.BUTTON1));
		verify(viewer).creator(false);
	}

	@Test
	public void recordedScreenTracksTheRenderedFrameAndNeverCarriesOver() throws Exception
	{
		Filepath file = mock(Filepath.class);
		when(file.isFile()).thenReturn(true);
		when(file.openInputStream()).thenReturn(new ByteArrayInputStream(ViewerTest.screenRows(false, true)));
		ReplayScreen recorded = new RecordingReader(TestJson.GSON).read(file).screen;
		BufferedImage frame = new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB);
		overlay.display(session, frame, "", List.of(), recorded, 1.25);
		overlay.update(2, 5, true);
		paint();
		verify(viewer).paintScreen(same(recorded), any(Graphics2D.class), eq(w), eq(h - 58), eq(1.25));
		overlay.appearance(true, false);
		paint();
		overlay.appearance(false, false);
		long next = overlay.open();
		overlay.display(next, frame, "");
		overlay.display(session, frame, "", List.of(), recorded, 2);
		paint();
		verifyNoMoreInteractions(viewer);
	}

	@Test
	public void controlsUseTheFullRecordingAndCaptureDragsOutside()
	{
		press(17, h - 16);
		release(17, h - 16);
		verify(viewer).toggle();
		press(40 + (w - 65) / 5, h - 16);
		verify(viewer).scrub(720);
		drag(w + 70, h, 0);
		verify(viewer).scrub(3600);
		release(w + 70, h);
		press(w - 14, 10);
		release(w - 14, 10);
		verify(viewer).clear();
	}

	@Test
	public void cameraGesturesAndResetStayLocal()
	{
		press(140, 100);
		drag(240, 140, 0);
		release(240, 140);
		assertNotEquals(ReplayCamera.HOME.yaw, overlay.camera().yaw, 0);
		float yaw = overlay.camera().yaw;
		press(200, 100);
		drag(280, 170, InputEvent.SHIFT_DOWN_MASK);
		release(280, 170);
		assertEquals(yaw, overlay.camera().yaw, 0);
		assertNotEquals(0, overlay.camera().x, 0);
		assertTrue(wheel(160, 100).isConsumed());
		assertTrue(overlay.camera().distance > ReplayCamera.HOME.distance);
		press(w - 80, 12);
		release(w - 80, 12);
		assertSame(ReplayCamera.HOME, overlay.camera());
		verifyNoInteractions(viewer);
	}

	@Test
	public void movesResizesAndStaysInsideTheCanvas()
	{
		int before = w;
		press(110, 12);
		drag(220, 52, 0);
		release(220, 52);
		paint();
		assertEquals(new Point(122, 80), overlay.getBounds().getLocation());
		press(w - 6, h - 6);
		drag(w + 74, h, 0);
		release(w + 74, h);
		paint();
		assertEquals(before + 80, w);
		canvas.setSize(765, 503);
		paint();
		assertTrue(x >= 0 && y >= 0 && x + w <= 765 && y + h <= 503);
	}

	@Test
	public void outsideAndClosedInputPassThroughAndOldFramesAreIgnored()
	{
		assertFalse(overlay.mousePressed(event(MouseEvent.MOUSE_PRESSED, -2, 10, 0)).isConsumed());
		assertFalse(overlay.mouseDragged(event(MouseEvent.MOUSE_DRAGGED, 30, 10, 0)).isConsumed());
		assertFalse(overlay.mouseReleased(event(MouseEvent.MOUSE_RELEASED, 30, 10, 0)).isConsumed());
		assertFalse(wheel(w + 10, 60).isConsumed());
		overlay.close();
		assertFalse(wheel(140, 80).isConsumed());
		assertNull(overlay.render(null));
		long replacement = overlay.open();
		BufferedImage current = new BufferedImage(5, 5, BufferedImage.TYPE_INT_RGB);
		overlay.display(replacement, current, "");
		assertNull(overlay.display(session, screen, ""));
		assertSame(current, overlay.display(replacement, null, ""));
	}
}
