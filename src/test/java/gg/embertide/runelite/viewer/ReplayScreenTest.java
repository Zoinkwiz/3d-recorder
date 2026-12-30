package gg.embertide.runelite.viewer;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import net.runelite.api.Client;
import net.runelite.api.SpritePixels;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.Filepath;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ReplayScreenTest
{
	private static final String START = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'}\n"
		+ "{'type':'player.position','payload':{'osrs':{'world_x':4,'world_y':8}}}\n";
	private static final String INVENTORY = "{'items':[[995,7]" + ",[-1,0]".repeat(27) + "]}";
	private static final int GOLD = new Color(255, 200, 65).getRGB();
	private final Client client = mock(Client.class);
	private final ItemManager items = mock(ItemManager.class);
	private final SpriteManager sprites = mock(SpriteManager.class);

	private static String row(double t, String type, String payload)
	{
		return "{'type':'osrs." + type + "','elapsed_s':" + t + ",'payload':" + payload + "}\n";
	}

	private static String widgets(double t, String payload)
	{
		return row(t, "widgets", payload);
	}

	private static ReplayScreen local(String data) throws Exception
	{
		Filepath file = mock(Filepath.class);
		when(file.isFile()).thenReturn(true);
		when(file.openInputStream()).thenReturn(new ByteArrayInputStream((START + data).getBytes(StandardCharsets.UTF_8)));
		return new RecordingReader(TestJson.GSON).read(file).screen;
	}

	private BufferedImage paint(ReplayScreen screen, int w, int h, double time, boolean ui, boolean clicks)
	{
		var out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		var g = out.createGraphics();
		try { screen.paint(g, w, h, time, ui, clicks, items, sprites, client); }
		finally { g.dispose(); }
		return out;
	}

	private static AsyncBufferedImage icon(Color color)
	{
		var image = new AsyncBufferedImage(mock(ClientThread.class), 36, 32, BufferedImage.TYPE_INT_ARGB);
		var g = image.createGraphics();
		g.setColor(color);
		g.fillRect(0, 0, 36, 32);
		g.dispose();
		return image;
	}

	private static int ink(BufferedImage image, int x, int y, int w, int h)
	{
		int pixels = 0;
		for (int i = x; i < x + w; i++)
			for (int j = y; j < y + h; j++)
				if (image.getRGB(i, j) >>> 24 != 0) pixels++;
		return pixels;
	}

	@Test
	public void prayerTooltipKeepsLineBreaksWrapsAndSeeks() throws Exception
	{
		var screen = local(widgets(0, "{'group':541,'whole':true,'c':[{'k':1,'type':4,'font':495,"
			+ "'at':[20,20,140,64],'align':[0,0,15],'text':'<col=ffffff>Level 37</col><br>Protect from Magic<br>Protection from magical attacks'}]}")
			+ widgets(1, "{'group':541,'c':[{'k':1,'text':'Level 43'}]}"));
		for (double t : new double[]{0, 1, 0})
		{
			var image = paint(screen, 765, 503, t, true, false);
			assertTrue(ink(image, 20, 20, 70, 15) > 0);
			assertEquals(0, ink(image, 90, 20, 70, 15));
			for (int line = 1; line <= 3; line++)
				assertEquals(t == 0, ink(image, 20, 20 + 15 * line, 140, 15) > 0);
			assertEquals(0, ink(image, 160, 20, 10, 64));
		}
	}

	@Test
	public void sidebarAndItsClicksKeepTheirShapeInAWideReplay() throws Exception
	{
		var screen = local(widgets(0, "{'canvas':[800,600],'rel':true}")
			+ widgets(0, "{'group':541,'whole':true,'c':[{'k':0,'type':3,'at':[700,500,80,80],'filled':true,'color':65280}]}")
			+ row(.1, "click", "{'at':[740,540],'action':'cc_op','group':541}"));
		var image = paint(screen, 640, 360, .1, true, true);
		assertEquals(0, image.getRGB(579, 300));
		assertEquals(Color.GREEN.getRGB(), image.getRGB(580, 300));
		assertEquals(Color.GREEN.getRGB(), image.getRGB(627, 347));
		assertEquals(0, image.getRGB(628, 348));
		assertEquals(GOLD, image.getRGB(604, 324));
	}

	@Test
	public void prayerSpritesKeepTheirCacheMarginsAcrossWidgetUpdates() throws Exception
	{
		var graphic = icon(Color.BLUE).getSubimage(0, 0, 14, 8);
		when(sprites.getSprite(42, 0)).thenReturn(graphic);
		var frame = mock(SpritePixels.class);
		when(frame.getMaxWidth()).thenReturn(24);
		when(frame.getMaxHeight()).thenReturn(24);
		when(frame.getOffsetX()).thenReturn(5);
		when(frame.getOffsetY()).thenReturn(9);
		when(client.getSprites(null, 42, 0)).thenReturn(new SpritePixels[]{frame});
		var screen = local(widgets(0, "{'group':541,'whole':true,'c':[{'k':0,'type':5,'sprite':42,'at':[10,10,24,24]}]}")
			+ widgets(1, "{'group':541,'c':[{'k':0,'at':[30,10,24,24]}]}"));
		for (int i = 0; i < 2; i++)
		{
			var image = paint(screen, 765, 503, i, true, false);
			int x = 15 + i * 20;
			assertEquals(14 * 8, ink(image, 0, 0, 60, 40));
			assertEquals(Color.BLUE.getRGB(), image.getRGB(x, 19));
			assertEquals(Color.BLUE.getRGB(), image.getRGB(x + 13, 26));
		}
		verify(client).getSprites(null, 42, 0);
	}

	@Test
	public void worldClicksUseTheWalkAndInteractionCrossFrames() throws Exception
	{
		var screen = local(row(1, "click", "{'at':[400,300],'canvas':[800,600],'action':'walk'}")
			+ row(2, "click", "{'at':[400,300],'canvas':[800,600],'action':'npc_first_option'}")
			+ row(3, "click", "{'at':[400,300],'canvas':[800,600],'action':'widget_target_on_game_object'}"));
		var frames = new SpritePixels[8];
		for (int i = 0; i < frames.length; i++)
		{
			frames[i] = mock(SpritePixels.class);
			when(frames[i].toBufferedImage()).thenReturn(icon(i < 4 ? Color.YELLOW : Color.RED));
		}
		when(client.getCrossSprites()).thenReturn(frames);
		assertEquals(Color.YELLOW.getRGB(), paint(screen, 640, 360, 1.21, false, true).getRGB(320, 180));
		verify(frames[2]).toBufferedImage();
		assertEquals(Color.RED.getRGB(), paint(screen, 640, 360, 2.31, false, true).getRGB(320, 180));
		verify(frames[7]).toBufferedImage();
		assertEquals(0, paint(screen, 640, 360, 2.4, false, true).getRGB(320, 180));
		assertEquals(Color.RED.getRGB(), paint(screen, 640, 360, 3, false, true).getRGB(320, 180));
		assertEquals(0, paint(screen, 640, 360, 3, true, false).getRGB(320, 180));
		when(client.getCrossSprites()).thenReturn(null);
		assertEquals(Color.RED.getRGB(), paint(screen, 640, 360, 2, false, true).getRGB(320, 180));
		assertEquals(Color.YELLOW.getRGB(), paint(screen, 640, 360, 1, false, true).getRGB(320, 180));
	}

	@Test
	public void fixedAndResizableUseTheRecordedCanvasMountAndItemDeltas() throws Exception
	{
		when(items.getImage(995, 7, true)).thenReturn(icon(Color.RED));
		when(items.getImage(4151, 1, false)).thenReturn(icon(Color.GREEN));
		for (int root : new int[]{548, 161, 164})
		{
			boolean resized = root != 548;
			int width = resized ? 1280 : 765, height = resized ? 720 : 503;
			int left = width - 200, top = height - 300;
			var screen = local(widgets(0, "{'canvas':[" + width + "," + height + "],'rel':true,'resizable':" + resized + "}")
				+ widgets(0, "{'group':" + root + ",'whole':true,'parent':-1,'c':[{'k':1,'type':0,'at':[" + left + "," + top + ",190,260],'scroll':[25,25]}]}")
				+ widgets(0, "{'group':149,'whole':true,'parent':" + ((root << 16) | 1) + ",'c':[{'k':0,'type':0,'at':[0,0,190,260],'scroll':[2,3]}]}")
				+ widgets(0, "{'group':149,'c':[{'k':0,'d':0,'type':5,'at':[16,8,36,32],'item':[995,7,1]}]}")
				+ row(.3, "click", "{'at':[" + (left + 30) + "," + (top + 20) + "]}")
				+ widgets(.5, "{'group':149,'c':[{'k':0,'d':0,'item':[4151,1,0]}]}")
				+ widgets(.6, "{'group':149,'c':[{'k':0,'hidden':true}]}")
				+ widgets(.7, "{'group':149,'c':[{'k':0,'hidden':false}]}")
				+ widgets(.8, "{'group':149,'c':[{'k':0,'d':0,'gone':true}]}")
				+ widgets(.9, "{'group':149,'closed':true}"));
			assertTrue(screen.hasInterface());
			assertTrue(screen.hasClicks());
			var open = paint(screen, width, height, .2, true, true);
			assertEquals(Color.RED.getRGB(), open.getRGB(left + 14, top + 5));
			assertEquals(0, open.getRGB(left + 13, top + 5));
			assertEquals(GOLD, paint(screen, width, height, .3, false, true).getRGB(left + 30, top + 20));
			assertEquals(Color.GREEN.getRGB(), paint(screen, width, height, .5, true, false).getRGB(left + 30, top + 20));
			assertEquals(0, paint(screen, width, height, .6, true, false).getRGB(left + 30, top + 20));
			assertEquals(Color.GREEN.getRGB(), paint(screen, width, height, .7, true, true).getRGB(left + 30, top + 20));
			assertEquals(0, paint(screen, width, height, .8, true, true).getRGB(left + 30, top + 20));
			assertEquals(0, paint(screen, width, height, 1, true, true).getRGB(left + 30, top + 20));
			var back = paint(screen, width/2, height/2, .2, true, true);
			assertEquals(Color.RED.getRGB(), back.getRGB((left + 30)/2, (top + 20)/2));
		}
	}

	@Test
	public void clickOnlyFilesKeepTheClickSizeAndExpireOnTheRecordingClock() throws Exception
	{
		var screen = local(row(0, "camera", "{'camera':[0,0,0,0,0,0,512,334]}")
			+ row(1, "click", "{'at':[620,400]}")
			+ row(1.1, "camera", "{'camera':[0,0,0,0,0,0,1200,800]}")
			+ row(1.15, "click", "{'at':[600,400]}")
			+ row(1.2, "click", "{'at':[800,500],'canvas':[1600,1000]}"));
		assertTrue(screen.hasClicks());
		assertFalse(screen.hasInterface());
		assertEquals(0, paint(screen, 765, 503, .99, false, true).getRGB(620, 400));
		assertEquals(GOLD, paint(screen, 765, 503, 1.2, true, true).getRGB(620, 400));
		assertEquals(GOLD, paint(screen, 640, 360, 1.15, false, true).getRGB(320, 180));
		assertEquals(0, paint(screen, 640, 360, 1.2, true, false).getRGB(320, 180));
		assertEquals(GOLD, paint(screen, 640, 360, 1.58, true, true).getRGB(320, 180));
		assertEquals(0, paint(screen, 640, 360, 1.6, true, true).getRGB(320, 180));
		verifyNoInteractions(items, sprites);
	}

	@Test
	public void legacyInventoryUsesTheOpenTabAndRepaintsWhenAnIconArrives() throws Exception
	{
		var coins = icon(new Color(0, true));
		when(items.getImage(995, 7, true)).thenReturn(coins);
		var screen = local(row(.1, "inventory", INVENTORY)
			+ widgets(.1, "{'group':1,'whole':true,'c':[{'k':0,'type':3,'alpha':255,'at':[0,0,20,20]}]}")
			+ row(.5, "interface", "{'panel':0}") + row(1, "interface", "{'panel':3}"));
		assertEquals(0, paint(screen, 765, 503, 0, true, false).getRGB(581, 237));
		assertNotEquals(Color.RED.getRGB(), paint(screen, 765, 503, .2, true, false).getRGB(581, 237));
		coins.setRGB(0, 0, Color.RED.getRGB());
		coins.loaded();
		assertEquals(Color.RED.getRGB(), paint(screen, 765, 503, .2, true, false).getRGB(581, 237));
		assertEquals(Color.RED.getRGB(), paint(screen, 765, 503, .3, true, false).getRGB(581, 237));
		verify(items, times(2)).getImage(995, 7, true);
		assertEquals(0, paint(screen, 765, 503, .6, true, false).getRGB(581, 237));
		assertEquals(Color.RED.getRGB(), paint(screen, 765, 503, 1, true, false).getRGB(581, 237));
	}

	@Test
	public void wholeGroupsReplaceOldComponentsAndSpritesAreClippedByTheirParents() throws Exception
	{
		when(sprites.getSprite(123, 0)).thenReturn(icon(Color.BLUE));
		var screen = local(widgets(0, "{'canvas':[765,503],'rel':true}")
			+ widgets(0, "{'group':548,'whole':true,'c':[{'k':1,'parent':1,'type':0,'at':[100,50,40,40]},"
				+ "{'k':2,'parent':1,'type':5,'at':[12,10,60,50],'tile':true,'sprite':123}]}")
			+ widgets(1, "{'group':548,'whole':true,'c':[{'k':1,'type':3,'filled':true,'color':65280,'at':[50,50,20,20]}]}")
			+ widgets(2, "{'group':548,'closed':true}"));
		var first = paint(screen, 765, 503, 0, true, false);
		assertEquals(Color.BLUE.getRGB(), first.getRGB(139, 65));
		assertEquals(0, first.getRGB(140, 65));
		var next = paint(screen, 765, 503, 1, true, false);
		assertEquals(0, next.getRGB(120, 65));
		assertEquals(Color.GREEN.getRGB(), next.getRGB(55, 55));
		assertEquals(0, paint(screen, 765, 503, 2, true, false).getRGB(55, 55));
	}

	@Test
	public void turningOffTheInterfaceClearsItUntilTheNextLayoutAndKeepsClicks() throws Exception
	{
		var screen = local(row(0, "inventory", INVENTORY)
			+ row(0, "interface", "{'panel':3}")
			+ row(1, "interface", "{'closed':true}")
			+ row(1, "click", "{'at':[50,50]}")
			+ row(2, "inventory", INVENTORY)
			+ row(2, "interface", "{'panel':3}"));
		assertNotEquals(0, paint(screen, 765, 503, .5, true, true).getRGB(581, 237));
		var hidden = paint(screen, 765, 503, 1, true, true);
		assertEquals(0, hidden.getRGB(581, 237));
		assertEquals(GOLD, hidden.getRGB(50, 50));
		assertNotEquals(0, paint(screen, 765, 503, 2, true, true).getRGB(581, 237));
		assertEquals(0, paint(screen, 765, 503, 1.5, true, true).getRGB(581, 237));
	}

	@Test
	public void ignoresMalformedRowsAndPrivateChannelsInPartyAndThumbnailReaders() throws Exception
	{
		var bad = local(row(0, "inventory", "{'items':[]}") + row(0, "click", "{'at':['120',-1]}")
			+ row(0, "click", "{'at':[90,80],'canvas':[10,10]}")
			+ widgets(0, "{'group':1,'whole':true,'no_text':true,'c':[{'k':0,'type':4,'at':[0,0,120,30],'text':'withheld'}]}")
			+ widgets(0, "{'group':2,'whole':true,'withheld':true,'c':[{'k':1,'type':5,'sprite':1}]}"));
		assertFalse(bad.hasInterface());
		assertFalse(bad.hasClicks());
		var untrusted = new RecordingReader(TestJson.GSON).read(new ByteArrayInputStream(ViewerTest.screenRows(true, true)));
		assertFalse(untrusted.screen.hasInterface());
		assertFalse(untrusted.screen.hasClicks());
	}
}
