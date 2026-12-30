package gg.embertide.runelite.viewer;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.function.DoubleFunction;
import java.util.zip.GZIPInputStream;

/** Autodetect after decompression so both local files and party copies can use either format. */
final class RecordingRows implements Closeable {
	private final BufferedInputStream input;
	private final RawRecordingReader raw;
	private final RecordingReader.LimitedInput limited;
	private final RecordingReader.Lines lines;
	private String line;
	int count;

	static RecordingRows open(Gson gson, BufferedInputStream in, int bufferSize) throws IOException {
		in.mark(2);
		boolean gzip=in.read()==31 && in.read()==139;
		in.reset();
		return new RecordingRows(gson, gzip ? new GZIPInputStream(in,bufferSize) : in, bufferSize);
	}

	RecordingRows(Gson gson, InputStream decoded) throws IOException { this(gson,decoded,16384); }

	private RecordingRows(Gson gson, InputStream decoded, int bufferSize) throws IOException {
		input=new BufferedInputStream(decoded,bufferSize);
		raw=RawRecordingReader.detect(gson,input);
		limited=raw == null ? new RecordingReader.LimitedInput(input) : null;
		lines=raw == null ? new RecordingReader.Lines(
			new BufferedReader(new InputStreamReader(limited,StandardCharsets.UTF_8)), bufferSize) : null;
	}

	JsonObject header() throws IOException {
		if(raw != null) return raw.next(null,32768);
		String first=lines.next(32768);
		if(first == null) throw new EOFException("Missing recording header.");
		return parse(first);
	}

	private static JsonObject parse(String text){
		RecordingReader.depth(text);
		return new JsonParser().parse(text).getAsJsonObject();
	}

	JsonObject next(DoubleFunction<MotionReader.Sink> replay) throws IOException {
		if(Thread.currentThread().isInterrupted()) throw new IOException("Loading cancelled.");
		if(raw != null){
			var row=raw.next(replay,RecordingReader.MAX_LINE);
			if(row != null) count++;
			return row;
		}
		while((line=lines.next()) != null){
			if(++count>250_000) throw new IOException("Recording exceeds the reader budget.");
			if(line.isBlank()) continue;
			try {
				return parse(line);
			} catch(RuntimeException e){
				throw new IOException("Invalid JSON at line " + count + ".", e);
			}
		}
		return null;
	}

	void expanded(int extra) throws IOException {
		if(line.length()*3+extra > RecordingReader.MAX_LINE
			&& line.getBytes(StandardCharsets.UTF_8).length+extra > RecordingReader.MAX_LINE){
			throw new IOException("Expanded motion exceeds the line budget.");
		}
		limited.counted(extra);
	}

	@Override
	public void close() throws IOException { input.close(); }
}
