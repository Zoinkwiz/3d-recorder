package gg.embertide.runelite.viewer;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPOutputStream;
import javax.imageio.ImageIO;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexDataBase;
import net.runelite.api.ModelData;
import net.runelite.client.callback.ClientThread;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ClipThumbnailTest
{
	private static byte[] clip(String at, double first) throws Exception
	{
		String rows = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs','clip':{'at_s':" + at + "}}\n"
			+ "{'type':'osrs.poses','elapsed_s':" + first + ",'payload':{'poses':[['player',80,80,0,0,0,-1,-1,0,-1,7]]}}\n"
			+ "{'type':'osrs.chatbox','payload':{'text':'private'}}\n"
			+ "{'type':'mccr.capture_end','elapsed_s':2}\n";
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (GZIPOutputStream out = new GZIPOutputStream(bytes))
		{
			out.write(rows.replace('\'', '"').getBytes(StandardCharsets.UTF_8));
		}
		return bytes.toByteArray();
	}

	private static double moment(String at, double first) throws Exception
	{
		return ClipThumbnail.moment(new RecordingReader(TestJson.GSON).read(new ByteArrayInputStream(clip(at, first))));
	}

	@Test
	public void usesTheActionBeforeTheTriggerAndSkipsUnoccupiedFrames() throws Exception
	{
		assertEquals(1.5, moment("1.8", 0), .00001);
		assertEquals(0, moment("0.1", 0), 0);
		assertEquals(.6, moment("0.1", .6), 0);
		assertEquals(1, moment("null", 0), 0);
		assertEquals(1, moment("'bad'", 0), 0);
		assertEquals(1, moment("999", 0), 0);
	}

	private static BufferedImage decode(byte[] jpeg) throws Exception
	{
		assertNotNull(jpeg);
		assertTrue(jpeg.length <= 56 * 1024 - 16);
		assertEquals(0xff, jpeg[0] & 255);
		assertEquals(0xd8, jpeg[1] & 255);
		BufferedImage image = ImageIO.read(new ByteArrayInputStream(jpeg));
		assertEquals(704, image.getWidth());
		assertEquals(396, image.getHeight());
		return image;
	}

	@Test
	public void theUploadWorkerRendersOnlyTheRecordedSceneFromAClientThreadSnapshot() throws Exception
	{
		Client client = mock(Client.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.NPC, 7)).thenReturn(new byte[]{1, 1, 0, 9, 0});
		ModelData data = mock(ModelData.class);
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		doReturn(FloatingSceneTest.triangle()).when(data).light(64, 850, -30, -50, -30);
		ClientThread thread = mock(ClientThread.class);
		CompletableFuture<BooleanSupplier> queued = new CompletableFuture<>();
		doAnswer(call -> {
			queued.complete(call.getArgument(0));
			return null;
		}).when(thread).invokeLater(any(BooleanSupplier.class));
		byte[] gzip = clip("1.8", 0);
		var worker = new ArrayDeque<Runnable>();
		CompletableFuture<byte[]> image = ClipThumbnail.render(TestJson.GSON, client, thread, gzip, worker::add);
		assertFalse(image.isDone());
		assertTrue(worker.isEmpty());
		BooleanSupplier snapshot = queued.get(3, TimeUnit.SECONDS);
		verifyNoInteractions(client);
		assertTrue(snapshot.getAsBoolean());
		verify(client).loadModelData(9);
		assertFalse(image.isDone());
		clearInvocations(client);
		worker.remove().run();
		BufferedImage still = decode(image.get(3, TimeUnit.SECONDS));
		assertTrue(Arrays.stream(still.getRGB(0, 0, 704, 396, null, 0, 704)).distinct().count() > 10);
		verifyNoInteractions(client);
	}

	@Test
	public void unavailableModelsRetryAtMostOncePerClientCycleThenStop() throws Exception
	{
		Client client = mock(Client.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		AtomicInteger cycle = new AtomicInteger();
		when(client.getGameCycle()).thenAnswer(call -> cycle.get());
		ClientThread thread = mock(ClientThread.class);
		doAnswer(call -> {
			BooleanSupplier capture = call.getArgument(0);
			for (int i = 0; i < 23; i++)
			{
				assertFalse(capture.getAsBoolean());
				assertFalse(capture.getAsBoolean());
				cycle.incrementAndGet();
			}
			assertTrue(capture.getAsBoolean());
			return null;
		}).when(thread).invokeLater(any(BooleanSupplier.class));
		assertNull(ClipThumbnail.render(TestJson.GSON, client, thread, clip("1", 0), Runnable::run).get());
		verify(client, times(24)).getTextureProvider();
	}

	@Test
	public void aStalledClientCannotBlockUploadOrProcessALateCapture() throws Exception
	{
		Client client = mock(Client.class);
		ClientThread thread = mock(ClientThread.class);
		assertNull(ClipThumbnail.render(TestJson.GSON, client, thread, new byte[]{0}, Runnable::run).get());
		verifyNoInteractions(thread);
		CompletableFuture<BooleanSupplier> queued = new CompletableFuture<>();
		doAnswer(call -> {
			queued.complete(call.getArgument(0));
			return null;
		}).when(thread).invokeLater(any(BooleanSupplier.class));
		byte[] gzip = clip("1", 0);
		CompletableFuture<byte[]> image = ClipThumbnail.render(TestJson.GSON, client, thread, gzip, Runnable::run);
		assertNull(image.get(3, TimeUnit.SECONDS));
		assertTrue(queued.get(1, TimeUnit.SECONDS).getAsBoolean());
		verifyNoInteractions(client);
	}

	@Test
	public void aVeryBusyFrameFitsTheByteLimitWithoutChangingDimensions() throws Exception
	{
		BufferedImage noise = new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB);
		Random random = new Random(78234);
		Arrays.setAll(((DataBufferInt) noise.getRaster().getDataBuffer()).getData(), i -> random.nextInt());
		decode(ClipThumbnail.jpeg(noise));
	}
}
