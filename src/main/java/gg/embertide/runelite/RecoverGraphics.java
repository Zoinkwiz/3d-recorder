package gg.embertide.runelite;

import com.google.gson.*;
import gg.embertide.runelite.viewer.RawRecordingReader;
import java.io.*;
import java.time.Instant;
import java.util.function.Function;
import java.util.zip.*;
import net.runelite.client.util.Filepath;
import static java.nio.file.StandardOpenOption.*;

// Recovery is deliberately local and explicit. Only accept the recorder's own
// completed files in this installation, never an arbitrary download or replay.
final class RecoverGraphics {
	static String save(Filepath folder, Filepath selected, Gson gson){
		try {
			String name=selected.getFileName();
			if(folder==null || !name.matches("osrs-[0-9]{8}-[0-9]{4}[-a-z0-9]*-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.e4d")
				|| !selected.equals(folder.joinSegment(name)) || !selected.isFile()){
				return "Select an original .e4d in your recording folder on the computer that recorded it.";
			}
			long modified=selected.getLastModifiedTime().toMillis();
			var output=folder.joinSegment("Recovered");
			output.createDirectories();
			var target=output.joinSegment(name);
			if(target.exists()) return "A copy already exists in Recovered. Your original is unchanged.";
			var draft=output.createTempFile("graphics-", ".tmp");
			try {
				try(var in=selected.openInputStream(); var out=draft.openOutputStream(WRITE,TRUNCATE_EXISTING)){
					String reason=copy(in,out,gson,modified,h -> CacheFingerprint.live(h,true));
					if(reason!=null) return reason;
				}
				if(modified!=selected.getLastModifiedTime().toMillis()) throw new IOException();
				draft.moveTo(target);
				return "Open the private copy in your recording folder under Recovered. The original is unchanged.";
			} finally { draft.deleteIfExists(); }
		} catch(IOException | RuntimeException invalid){
			return "Couldn’t save a copy. Check the recording is complete and the folder is writable.";
		}
	}

	static String copy(InputStream input, OutputStream output, Gson gson, long modified,
		Function<JsonObject,String> identify) throws IOException {
		try(var in=new BufferedInputStream(new GZIPInputStream(input)); var out=new GZIPOutputStream(output)){
			// Copy the actual frames as the bounded reader validates them. Re-encoding
			// motion could change the dictionary, elapsed times or actor references.
			class Frames extends FilterInputStream {
				boolean copying;
				Frames(InputStream source){ super(source); }
				public int read() throws IOException {
					int value=super.read();
					if(copying && value>=0) out.write(value);
					return value;
				}
				public int read(byte[] data,int at,int length) throws IOException {
					int n=super.read(data,at,length);
					if(copying && n>0) out.write(data,at,n);
					return n;
				}
			}
			var frames=new Frames(in);
			var reader=new RawRecordingReader(gson,frames);
			var header=reader.next();
			var osrs=header.getAsJsonObject("osrs");
			if(osrs.has("cache_id")) return "This recording already has a graphics ID. Keep the original.";
			long start=Instant.parse(header.get("started_at").getAsString()).toEpochMilli();
			if(!"osrs".equals(header.get("game").getAsString()) || !MccrSession.FORMAT.equals(header.get("format").getAsString())
				|| !header.get("recorder").getAsString().startsWith("embertide-runelite/")
				|| !header.getAsJsonObject("world").get("revision").equals(osrs.get("cache_revision"))
				|| start>modified) throw new IOException();
			String id=identify.apply(header);
			if(id==null) return "Couldn’t verify the original graphics. The game may have updated. Keep the original and try again on the recording computer.";
			osrs.addProperty("cache_id",id);
			byte[] json=header.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
			if(json.length>RawFrames.MAX_FRAME) throw new IOException();
			var first=RawFrames.jsonBuffer(json.length,true);
			out.write(first,0,first.length-json.length);
			out.write(json);
			frames.copying=true;
			boolean ended=false;
			for(JsonObject row; (row=reader.next())!=null; ){
				String type=row.get("type").getAsString();
				if(ended || "embertide.assets".equals(type)) throw new IOException();
				ended="mccr.capture_end".equals(type);
				if(ended){
					double seconds=row.get("elapsed_s").getAsDouble();
					if(!Double.isFinite(seconds) || seconds<0 || Math.abs(start+seconds*1000-modified)>60_000)
						return "The recording’s dates don’t match. Try the original file on the recording computer.";
				}
			}
			if(!ended) throw new IOException();
			return null;
		}
	}
}
