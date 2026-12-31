package gg.embertide.runelite;

import com.google.gson.*;
import gg.embertide.runelite.viewer.RawRecordingReader;
import java.io.*;
import java.time.Instant;
import java.util.zip.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class RecoverGraphicsTest {
	private final Gson gson=new Gson();
	private final String id="7cad8b8b198f3cf2c3a6f0dbec904662";
	private final long modified=Instant.parse("2026-12-20T12:00:00Z").toEpochMilli();

	private byte[] recording(String... types) throws IOException {
		var h=new JsonObject();
		h.addProperty("type","mccr.header");
		h.addProperty("format",MccrSession.FORMAT);
		h.addProperty("game","osrs");
		h.addProperty("recorder",MccrSession.RECORDER);
		h.addProperty("started_at",Instant.ofEpochMilli(modified-1200000).toString());
		h.add("world",gson.fromJson("{\"revision\":243}",JsonObject.class));
		h.add("osrs",gson.fromJson("{\"cache_revision\":243}",JsonObject.class));
		var data=new ByteArrayOutputStream();
		var encoder=new RowEncoder(gson,true);
		try(var out=new GZIPOutputStream(data)){
			out.write(encoder.encode(h));
			for(String type : types){
				var row=new JsonObject();
				row.addProperty("type",type);
				row.addProperty("elapsed_s",1200);
				out.write(encoder.encode(row));
			}
		}
		return data.toByteArray();
	}

	@Test public void onlyACompletedUnpinnedOriginalCanBeRecovered() throws Exception {
		byte[] bytes=recording("osrs.camera","mccr.capture_end");
		var target=new ByteArrayOutputStream();
		assertNull(RecoverGraphics.copy(new ByteArrayInputStream(bytes),target,gson,modified,h->id));
		var recovered=target.toByteArray();
		try(var in=new GZIPInputStream(new ByteArrayInputStream(recovered))){
			var reader=new RawRecordingReader(gson,in);
			assertEquals(id,reader.next().getAsJsonObject("osrs").get("cache_id").getAsString());
			assertEquals("osrs.camera",reader.next().get("type").getAsString());
			assertEquals("mccr.capture_end",reader.next().get("type").getAsString());
			assertNull(reader.next());
		}
		assertNotNull(RecoverGraphics.copy(new ByteArrayInputStream(recovered),OutputStream.nullOutputStream(),
			gson,modified,h->{throw new AssertionError("must not replace an existing ID");}));
		assertNotNull(RecoverGraphics.copy(new ByteArrayInputStream(bytes),OutputStream.nullOutputStream(),gson,modified,h->null));
		assertNotNull(RecoverGraphics.copy(new ByteArrayInputStream(bytes),OutputStream.nullOutputStream(),gson,modified+61000,h->id));
	}

	@Test public void missingEndConflictingEvidenceAndCorruptionAreRejected() throws Exception {
		byte[] damaged=recording("mccr.capture_end");
		damaged[damaged.length-8]^=1;
		for(byte[] input : new byte[][]{recording(),recording("embertide.assets","mccr.capture_end"),
			recording("mccr.capture_end","osrs.camera"),damaged}){
			assertThrows(IOException.class,()->RecoverGraphics.copy(new ByteArrayInputStream(input),
				OutputStream.nullOutputStream(),gson,modified,h->id));
		}
	}
}
