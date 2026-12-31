package gg.embertide.runelite;

import com.google.gson.JsonObject;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.zip.GZIPInputStream;
import net.runelite.client.RuneLite;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Read only the LIVE reference tables, never models, account files or a path from a recording.
 * Called by the file worker. A failed observation must leave the original header usable. */
final class CacheFingerprint {
	private static final int INDEX_BYTES=23*6;
	private static final int MAX_TABLE=4_000_000, MAX_PLAIN=8_000_000;
	private static final Properties known=new Properties();

	static {
		try(InputStream in=CacheFingerprint.class.getResourceAsStream("cache-revisions.properties")){
			if(in!=null) known.load(in);
		} catch(IOException ignored){ known.clear(); }
	}

	static String live(JsonObject header, boolean recovery){
		try {
			return identify(RuneLite.RUNELITE_DIR.toPath().resolve("jagexcache/oldschool/LIVE"),header,recovery);
		} catch(RuntimeException | LinkageError unavailable){ return null; }
	}

	static String identify(Path root, JsonObject header, boolean recovery){
		try {
			if(!"osrs".equals(header.get("game").getAsString()) || !RowTypes.HEADER.equals(header.get("type").getAsString())) return null;
			var osrs=header.getAsJsonObject("osrs");
			if(osrs.has("cache_id") || !osrs.has("cache_revision") || !header.has("started_at")) return null;
			int revision=osrs.get("cache_revision").getAsInt();
			if(!osrs.get("cache_revision").equals(header.getAsJsonObject("world").get("revision"))) return null;
			if(revision<=0 || !Integer.toString(revision).equals(osrs.get("cache_revision").toString())) return null;
			Instant start=Instant.parse(header.get("started_at").getAsString());
			if(start.isAfter(Instant.now())) return null;
			Path index=root.resolve("main_file_cache.idx255"), data=root.resolve("main_file_cache.dat2");
			var before=stat(index);
			var disk=stat(data);
			long updated=before.lastModifiedTime().toMillis();
			if(before.size()!=INDEX_BYTES || updated<=0 || updated>start.toEpochMilli()) return null;
			String id;
			try(var pointers=FileChannel.open(index,StandardOpenOption.READ,NOFOLLOW_LINKS);
				var file=FileChannel.open(data,StandardOpenOption.READ,NOFOLLOW_LINKS)){
				id=fingerprint(read(pointers,0,INDEX_BYTES),file);
			}
			if(!same(before,stat(index)) || !same(disk,stat(data))) return null;
			// A live capture may precede publication. A historical repair needs
			// a reviewed association, never just today's client revision.
			return compatible(id,revision,start,recovery) ? id : null;
		} catch(IOException | java.security.NoSuchAlgorithmException | RuntimeException | LinkageError unavailable){
			return null;
		}
	}

	static boolean compatible(String id,int revision,Instant start,boolean recovery){
		String entry=known.getProperty(id);
		if(entry==null) return !recovery;
		String[] fields=entry.split(",",2);
		if(!Integer.toString(revision).equals(fields[0])) return false;
		// A later patch already seen before capture rules out a stale historical
		// installation. The clock alone never identifies a pack.
		return !recovery || fields.length==1 || start.isBefore(Instant.parse(fields[1]));
	}

	private static BasicFileAttributes stat(Path file) throws IOException {
		var value=Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS);
		if(!value.isRegularFile()) throw new IOException();
		return value;
	}

	private static boolean same(BasicFileAttributes a, BasicFileAttributes b){
		return a.size()==b.size() && a.lastModifiedTime().equals(b.lastModifiedTime()) && Objects.equals(a.fileKey(),b.fileKey());
	}

	private static ByteBuffer read(FileChannel file, long offset, int length) throws IOException {
		var bytes=ByteBuffer.allocate(length);
		while(bytes.hasRemaining()) if(file.read(bytes,offset+bytes.position())<=0) throw new EOFException();
		return bytes.flip();
	}

	private static int medium(ByteBuffer data){
		return (data.getShort()&65535)<<8 | (data.get()&255);
	}

	// JS5 index 255 contains every reference table except the reserved slot 16.
	private static String fingerprint(ByteBuffer pointers, FileChannel file) throws IOException, java.security.NoSuchAlgorithmException {
		var hash=MessageDigest.getInstance("SHA-256");
		for(int i=0;i<23;i++){
			int length=medium(pointers), sector=medium(pointers);
			if(i==16){
				if(length!=0 || sector!=0) throw new IOException();
				continue;
			}
			if(length<5 || length>MAX_TABLE) throw new IOException();
			var table=ByteBuffer.allocate(length);
			for(int part=0;table.hasRemaining();part++){
				if(sector==0) throw new IOException();
				var block=read(file,520L*sector,8+Math.min(512,table.remaining()));
				if(block.getShort()!=i || block.getShort()!=part) throw new IOException();
				sector=medium(block);
				if(block.get()!=(byte)255) throw new IOException();
				table.put(block);
			}
			if(sector!=0) throw new IOException();
			if(i!=0) hash.update((byte)'\n');
			append(hash,i,unpack(table.flip()));
		}
		var id=new StringBuilder(32);
		for(byte b : Arrays.copyOf(hash.digest(),16)) id.append(Integer.toHexString(256+(b&255)).substring(1));
		return id.toString();
	}

	private static ByteBuffer unpack(ByteBuffer table) throws IOException {
		int codec=table.get(), size=table.getInt();
		if(codec==0 && size==table.remaining()) return table;
		int length=table.getInt();
		if(size!=table.remaining() || length<1 || length>MAX_PLAIN || (codec!=1 && codec!=2)) throw new IOException();
		// JS5 omits the four-byte header on bzip2 streams.
		if(codec==1) table.putInt(5,0x425a6831);
		int at=codec==1 ? 5 : 9;
		var source=new ByteArrayInputStream(table.array(),at,table.limit()-at);
		try(InputStream in=codec==1 ? new BZip2CompressorInputStream(source) : new GZIPInputStream(source)){
			byte[] bytes=in.readNBytes(length);
			if(bytes.length!=length || in.read()!=-1) throw new IOException();
			return ByteBuffer.wrap(bytes);
		}
	}

	private static int number(ByteBuffer b, int protocol){
		return protocol==7 && b.get(b.position())<0 ? b.getInt() & Integer.MAX_VALUE : b.getShort() & 65535;
	}

	// The pack hashes ordered index:version;archive,signedCRC,version lines.
	static void append(MessageDigest hash, int index, ByteBuffer b) throws IOException {
		int protocol=b.get(), revision=b.getInt(), flags=b.get();
		if((protocol!=6 && protocol!=7) || (flags & ~5)!=0) throw new IOException();
		int count=number(b,protocol);
		if(count<1 || count>b.remaining()/12) throw new IOException();
		int[] ids=new int[count];
		for(int i=0,id=0;i<count;i++){
			int delta=number(b,protocol);
			if(i>0 && delta==0) throw new IOException();
			ids[i]=id=Math.addExact(id,delta);
		}
		if((flags&1)!=0) b.position(b.position()+count*4);
		var checksums=b.asIntBuffer();
		b.position(b.position()+count*((flags&4)==0 ? 4 : 12));
		var line=new StringBuilder().append(index).append(':').append(revision);
		for(int id : ids) line.append(';').append(id).append(',').append(checksums.get()).append(',').append(b.getInt());
		// A truncated table can contain every CRC but lack its file directory.
		int files=0;
		for(int i=0;i<count;i++) files=Math.addExact(files,number(b,protocol));
		if(files>b.remaining()/2) throw new IOException();
		for(int i=0;i<files;i++) number(b,protocol);
		if(b.remaining()!=((flags&1)==0 ? 0 : files*4)) throw new IOException();
		hash.update(line.toString().getBytes(US_ASCII));
	}
}
