package gg.embertide.runelite;

import com.google.gson.*;
import java.io.*;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.zip.*;
import javax.swing.SwingUtilities;
import net.runelite.client.util.*;

// Queue and encoder state use the recorder monitor. The io lock serializes all stream transitions.
public final class MccrFileRecorder implements Recorder {
	public static final String STUDIO_URL="https://embertide.gg/studio/?source=runelite";
	public static final String MOTION_XY="delta-milli";
	public static final String BINARY_MOTION="binary-v1";
	public static final String EXTENSION=".e4d";
	static final int MAX_BYTES=120*1024*1024;
	static final int END_RESERVE=16*1024;
	static final int MAX_RECORDS=120_000;
	static final long FLUSH_NANOS=1_000_000_000L;
	private final Gson gson;
	private final Filepath directory;
	private final Supplier<String> stem;
	private final Executor worker;
	private final int capacity;

	private final List<PackedRows.Chunk> pending=new ArrayList<>();
	private int count;
	private Filepath sealed;
	private String name;
	private State state=State.IDLE;
	private String error="";
	private int bytes;
	private boolean full;
	private CompletableFuture<Void> saving;
	private final Object io=new Object();
	private Filepath partial;
	private GZIPOutputStream out;
	private int written;
	private boolean finished, draining;
	private long drainedAt=System.nanoTime()-FLUSH_NANOS;
	private RowEncoder encoder;
	private boolean raw;
	private JsonObject opening;
	private int headerBytes;
	private final Function<JsonObject,String> identify;

	public MccrFileRecorder(Gson gson, Filepath directory, Supplier<String> stem, Executor worker){
		this(gson, directory, stem, worker, MAX_BYTES);
	}

	MccrFileRecorder(Gson gson, Filepath directory, Supplier<String> stem, Executor worker, int capacity){
		this(gson,directory,stem,worker,capacity,h -> CacheFingerprint.live(h,false));
	}

	MccrFileRecorder(Gson gson, Filepath directory, Supplier<String> stem, Executor worker, int capacity,
		Function<JsonObject,String> identify){
		this.identify=identify;
		this.gson=gson;
		this.directory=directory;
		this.stem=stem;
		this.worker=worker;
		this.capacity=capacity;
	}

	@Override public synchronized State state(){ return state; }

	@Override public synchronized String error(){ return error; }

	public synchronized Filepath path(){ return sealed; }

	@Override public synchronized boolean full(){ return full; }

	@Override
	public synchronized CompletableFuture<Void> open(JsonObject header){
		if(state != State.IDLE) return CompletableFuture.failedFuture(new IllegalStateException("Recording already opened."));

		name=stem.get() + "-" + UUID.randomUUID();
		sealed=directory.joinSegment(name+EXTENSION);
		state=State.READY;
		raw=RowEncoder.compacts(header);
		encoder=new RowEncoder(gson,raw);
		if(raw && header.has("started_at") && !header.getAsJsonObject("osrs").has("cache_id")){
			opening=header.deepCopy();
		}
		if(!enqueue(header,false)){
			state=State.FAILED;
			error="The recording header exceeds the size budget.";
			return CompletableFuture.failedFuture(new IOException(error));
		}
		return CompletableFuture.completedFuture(null);
	}

	@Override
	public synchronized boolean enqueue(JsonObject record, boolean control){
		if(state != State.READY || (full && !control)) return false;
		byte[] row=encoder.encode(record);
		int plain=encoder.plain();
		if((raw && plain > RawFrames.MAX_FRAME+1)
			|| bytes+plain > capacity-(control ? 0 : END_RESERVE)
			|| count >= MAX_RECORDS+(control ? 1 : 0)){
			full=true;
			return false;
		}
		pending.add(new PackedRows.Chunk(row,1,false));
		if(count==0) headerBytes=plain;
		count++;
		bytes += plain;
		encoder.kept();
		// Wait for adopt() to accept a clip before opening its partial file.
		if(count>1 || !record.has("clip")) startDrain();
		return true;
	}

	@Override
	public synchronized boolean adopt(PackedRows packed){
		if(state != State.READY || full || count!=1 || encoder.raw() != packed.encoder.raw()) return false;
		if(packed.oversize || bytes+packed.plain > capacity-END_RESERVE || count+packed.rows > MAX_RECORDS){
			full=true;
			return false;
		}
		pending.addAll(packed.chunks);
		count += packed.rows;
		bytes += (int) packed.plain;
		encoder=packed.encoder;
		startDrain();
		return true;
	}

	private void startDrain(){
		if(!draining && System.nanoTime()-drainedAt >= FLUSH_NANOS){
			draining=true;
			drainedAt=System.nanoTime();
			try {
				worker.execute(this::drain);
			} catch(RuntimeException e){
				draining=false;
			}
		}
	}

	private void drain(){
		synchronized (io){
			try {
				if(state() == State.READY) writePending();
			} catch(IOException | RuntimeException failed){
				closeStream();
			} finally {
				synchronized (this){ draining=false; }
			}
		}
	}

	private void writePending() throws IOException {
		// Both the live partial and the finished file start with this same
		// frame. Never re-read the installation on a failed flush or retry.
		if(opening!=null){
			JsonObject header=opening;
			opening=null;
			String id=identify.apply(header);
			if(id!=null){
				header.getAsJsonObject("osrs").addProperty("cache_id",id);
				var first=new RowEncoder(gson,true);
				byte[] frame=first.encode(header);
				synchronized(this){
					int next=bytes-headerBytes+first.plain();
					if(first.plain()<=RawFrames.MAX_FRAME+1 && next<=capacity-END_RESERVE){
						pending.set(0,new PackedRows.Chunk(frame,1,false));
						bytes=next;
					}
				}
			}
		}
		List<PackedRows.Chunk> chunks;
		synchronized (this){
			chunks=new ArrayList<>(pending);
		}
		if(out == null){
			Filepath broken=partial;
			int kept=written;
			openPartial();
			if(broken != null){
				try {
					copyRows(broken);
				} catch(IOException | RuntimeException e){
					closeStream();
					Filepath failed=partial;
					partial=broken;
					written=kept;
					try { failed.deleteIfExists(); }
					catch(IOException | RuntimeException cleanup){ e.addSuppressed(cleanup); }
					throw e;
				}
			}
		}
		int rows=0;
		for(var chunk : chunks){
			chunk.writeTo(out);
			rows += chunk.rows;
		}
		out.flush();
		written += rows;
		synchronized (this){
			pending.subList(0, chunks.size()).clear();
		}
	}

	private void openPartial() throws IOException {
		directory.createDirectories();
		Filepath fresh=directory.joinSegment(name + "-" + UUID.randomUUID()+EXTENSION + ".partial");
		out=new GZIPOutputStream(new BufferedOutputStream(
			fresh.openOutputStream(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), 64*1024), 64*1024, true);
		partial=fresh;
	}

	// Copy only confirmed rows. A failed flush may have left bytes from the next batch.
	private void copyRows(Filepath broken) throws IOException {
		int want=written;
		if(raw){
			if(want>0){
				try (InputStream file=broken.openInputStream();
					InputStream in=new BufferedInputStream(new GZIPInputStream(file, 64*1024))){
					RawFrames.copyPrefix(in,out,want);
				}
			}
			out.flush();
			broken.deleteIfExists();
			return;
		}
		written=0;
		var line=new ByteArrayOutputStream();
		var buffer=new byte[64*1024];
		try (InputStream file=broken.openInputStream(); InputStream in=new GZIPInputStream(file, 64*1024)){
			int read;
			while(written < want && (read=in.read(buffer))>0){
				int from=0;
				for(int i=0; i < read && written < want; i++){
					if(buffer[i] == '\n'){
						line.write(buffer, from, i+1-from);
						line.writeTo(out);
						line.reset();
						written++;
						from=i+1;
					}
				}
				if(written < want) line.write(buffer,from,read-from);
			}
		} catch(EOFException | ZipException cutOff){
		}
		out.flush();
		broken.deleteIfExists();
	}

	void dropStream(){
		synchronized (io){
			closeStream();
		}
	}

	private void closeStream(){
		if(out != null){
			try { out.close(); } catch(IOException ignored){ }
			out=null;
		}
	}

	@Override
	public synchronized CompletableFuture<Void> finish(){
		if(state == State.COMPLETE || state == State.IDLE) return CompletableFuture.completedFuture(null);
		if(state == State.FINISHING) return saving;
		state=State.FINISHING;
		error="";
		saving=new CompletableFuture<>();
		try {
			worker.execute(this::write);
		} catch(RuntimeException e){
			failed(e);
		}
		return saving;
	}

	private void write(){
		synchronized (io){
			try {
				if(!finished){
					writePending();

					out.finish();
					out.close();
					out=null;
					finished=true;
				}

				partial.moveTo(sealed);
				partial=null;
				finished=false;
				written=0;
				synchronized (this){
					state=State.COMPLETE;
				}
				saving.complete(null);
			} catch(IOException | RuntimeException e){
				closeStream();
				failed(e);
			}
		}
	}

	private synchronized void failed(Exception e){
		state=State.FAILED;
		error="Could not save the recording: " + e.getMessage();
		saving.completeExceptionally(e);
	}

	public void discard(){
		synchronized (io){
			synchronized (this){
				if(state != State.FAILED) throw new IllegalStateException("Only a failed save can be discarded.");
				pending.clear();
				state=State.COMPLETE;
			}
			closeStream();
			if(partial != null){
				try { partial.deleteIfExists(); } catch(IOException | RuntimeException ignored){ }
				partial=null;
			}
			finished=false;
			written=0;
		}
	}

	@Override
	public CompletableFuture<Void> openStudio(){
		if(state() != State.COMPLETE){
			return CompletableFuture.failedFuture(new IOException("Save the recording before opening Studio."));
		}
		SwingUtilities.invokeLater(() -> LinkBrowser.browse(STUDIO_URL));
		return CompletableFuture.completedFuture(null);
	}
}
