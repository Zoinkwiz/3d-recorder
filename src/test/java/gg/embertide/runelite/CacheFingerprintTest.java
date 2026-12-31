package gg.embertide.runelite;

import com.google.gson.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;
import net.runelite.client.util.Filepath;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class CacheFingerprintTest {
	@Rule public TemporaryFolder temp=new TemporaryFolder();
	private final Gson gson=new Gson();
	private final String expected="117a0b9b314894378c7ba892455c3bb2";

	private JsonObject header(){
		var h=gson.fromJson("{\"type\":\"mccr.header\",\"format\":\"mccr/0.1\",\"game\":\"osrs\","
			+"\"world\":{\"revision\":243},\"osrs\":{\"cache_revision\":243},\"recorder\":\"embertide-runelite/0.10.0\"}",JsonObject.class);
		h.addProperty("started_at",Instant.now().minusSeconds(5).toString());
		return h;
	}

	// Synthetic reference tables with one archive, a negative CRC and one file.
	private Path installation() throws IOException {
		var root=temp.newFolder().toPath();
		var index=ByteBuffer.allocate(138);
		var disk=ByteBuffer.allocate(24*520);
		for(int i=0;i<23;i++){
			if(i==16) continue;
			byte[] table=ByteBuffer.allocate(22).put((byte)6).putInt(42).put((byte)0).putShort((short)1)
				.putShort((short)4).putInt(-7).putInt(11).putShort((short)1).putShort((short)0).array();
			int codec=i%3;
			var bytes=new ByteArrayOutputStream();
			if(codec==0) bytes.write(table);
			else try(OutputStream zip=codec==1 ? new BZip2CompressorOutputStream(bytes,1) : new GZIPOutputStream(bytes)){ zip.write(table); }
			int skip=codec==1 ? 4 : 0, size=bytes.size()-skip;
			index.position(i*6);
			index.put((byte)0).putShort((short)(size+(codec==0 ? 5 : 9))).put((byte)0).putShort((short)(i+1));
			disk.position((i+1)*520);
			disk.putShort((short)i).putInt(0).put((byte)0).put((byte)255).put((byte)codec).putInt(size);
			if(codec!=0) disk.putInt(table.length);
			disk.put(bytes.toByteArray(),skip,size);
		}
		Files.write(root.resolve("main_file_cache.dat2"),disk.array());
		Files.setLastModifiedTime(Files.write(root.resolve("main_file_cache.idx255"),index.array()),FileTime.fromMillis(1000));
		return root;
	}

	@Test public void canonicalReferenceIdentityAndHistoricalGuard() throws Exception {
		var root=installation();
		var h=header();
		// First 16 SHA-256 bytes of lines "i:42;4,-7,11" for all 22 indexes.
		assertEquals(expected,CacheFingerprint.identify(root,h,false));
		assertNull(CacheFingerprint.identify(root,h,true));
		h.getAsJsonObject("osrs").addProperty("cache_id","existing");
		assertNull(CacheFingerprint.identify(root,h,false));
		h=header();
		h.addProperty("started_at",Instant.now().plusSeconds(600).toString());
		assertNull(CacheFingerprint.identify(root,h,false));
		Files.setLastModifiedTime(root.resolve("main_file_cache.idx255"),FileTime.from(Instant.now()));
		assertNull(CacheFingerprint.identify(root,header(),false));
	}

	@Test public void laterPatchesAndContradictoryRevisionsBlockRecovery(){
		String id="9ec02fa26eb3940a728de1c2e40d89b0";
		var before=Instant.parse("2026-12-16T12:00:00Z");
		assertTrue(CacheFingerprint.compatible(id,243,before,true));
		assertFalse(CacheFingerprint.compatible(id,241,before,true));
		assertFalse(CacheFingerprint.compatible(id,243,before.plusSeconds(7200),true));
	}

	@Test public void rejectsIncompleteChangedAndCorruptTables() throws Exception {
		var root=installation();
		Path file=root.resolve("main_file_cache.dat2");
		var original=Files.readAllBytes(file);
		for(int offset : new int[]{520,523,526,527,528,533,539,1040+17}){
			byte[] data=original.clone();
			// Protocol 6 and 7 both encode small IDs identically. Use an invalid protocol.
			data[offset]^=offset==533 ? 8 : 1;
			Files.write(file,data);
			assertNull("offset "+offset,CacheFingerprint.identify(root,header(),false));
		}
		Files.write(file,Arrays.copyOf(original,23*520));
		assertNull(CacheFingerprint.identify(root,header(),false));
		Files.write(file,original);
		Files.write(root.resolve("main_file_cache.idx255"),new byte[6],StandardOpenOption.APPEND);
		assertNull(CacheFingerprint.identify(root,header(),false));
	}

	private JsonObject first(ByteArrayOutputStream bytes) throws IOException {
		try(var in=new GZIPInputStream(new ByteArrayInputStream(bytes.toByteArray()))){
			RawFrames.readMagic(in);
			assertEquals(0,in.read());
			return gson.fromJson(new String(in.readNBytes(RawFrames.readUnsigned(in)),java.nio.charset.StandardCharsets.UTF_8),JsonObject.class);
		}
	}

	@Test public void partialAndSealedFileUseOneObservationEvenWhenFinishingImmediately() throws Exception {
		for(String mode : List.of("partial","immediate","unavailable","existing")){
			var h=header();
			var bytes=new ByteArrayOutputStream();
			var folder=mock(Filepath.class);
			when(folder.joinSegment(anyString())).thenReturn(folder);
			when(folder.openOutputStream(any(),any())).thenReturn(bytes);
			var pending=new ArrayDeque<Runnable>();
			var reads=new AtomicInteger();
			if(mode.equals("existing")) h.getAsJsonObject("osrs").addProperty("cache_id","a".repeat(32));
			var file=new MccrFileRecorder(gson,folder,()->"scene",pending::add,100000,copy->{
				reads.incrementAndGet();
				return mode.equals("unavailable") ? null : expected;
			});
			file.open(h).join();
			assertEquals(0,reads.get());
			if(mode.equals("partial")){
				pending.remove().run();
				assertEquals(expected,first(bytes).getAsJsonObject("osrs").get("cache_id").getAsString());
			}
			var done=file.finish();
			while(!pending.isEmpty()) pending.remove().run();
			done.join();
			var actual=first(bytes).getAsJsonObject("osrs");
			assertEquals(mode.equals("existing") ? 0 : 1,reads.get());
			assertEquals(mode.equals("existing"),h.getAsJsonObject("osrs").has("cache_id"));
			if(mode.equals("unavailable")) assertFalse(actual.has("cache_id"));
			else assertEquals(mode.equals("existing") ? "a".repeat(32) : expected,actual.get("cache_id").getAsString());
		}
	}
}
