package gg.embertide.runelite;

import com.google.gson.*;
import gg.embertide.runelite.viewer.ClipThumbnail;
import gg.embertide.runelite.viewer.RawRecordingReader;
import java.io.*;
import java.nio.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import java.security.*;
import java.util.*;
import java.util.function.Predicate;
import java.util.zip.*;
import lombok.AllArgsConstructor;
import okhttp3.HttpUrl;

// Filter a copy before hashing. Consent belongs to one upload, including retries.
final class ClipShare {
	private static final ResourceBundle MESSAGES=ResourceBundle.getBundle("gg.embertide.runelite.sharing",Locale.ROOT);
	static final String API="https://api.embertide.gg";
	static final String SITE="https://embertide.gg";
	static final String TV="https://embertide.tv/dink/";

	static final Set<String> STORAGE_HOSTS=Set.of("embertide-media.s3.us-east-1.amazonaws.com",
		"embertide-prod-media-789165946529.s3.us-east-1.amazonaws.com");

	static final int PART=6291456;
	private static final Map<String, String> JSON=Map.of("content-type","application/json");

	static final Set<String> SCREEN_ROWS=Set.of("osrs.inventory", "osrs.equipment", "osrs.spellbook", "osrs.interface",
		"osrs.widgets", "osrs.chatbox", "osrs.click");

	private static final class Row { String type; }

	private static String rowType(String line, Gson gson){
		try {
			Row row=gson.fromJson(line,Row.class);
			return row != null && row.type != null ? row.type : "";
		} catch(JsonParseException e){ return ""; }
	}

	@AllArgsConstructor
	static final class Parts {
		final boolean screen, microphone;
	}

	static byte[] forUpload(byte[] file, Gson gson, boolean includeScreen, byte[] thumbnail) throws IOException {
		var out=new ByteArrayOutputStream(file.length);
		try (var zip=new GZIPOutputStream(out);
			var source=new BufferedInputStream(new GZIPInputStream(new ByteArrayInputStream(file)))){
			if(RawFrames.detected(source)){
				var reader=new RawRecordingReader(gson,source);
				writeHeader(zip,reader.next());
				for(JsonObject row; (row=reader.next()) != null; ){
					writeRow(zip,row.toString(),gson,includeScreen);
				}
			} else {
				var in=new BufferedReader(new InputStreamReader(source,UTF_8));
				writeHeader(zip,gson.fromJson(in.readLine(),JsonObject.class));
				for(String line; (line=in.readLine()) != null; ){
					writeRow(zip,line,gson,includeScreen);
				}
			}
		} catch(JsonParseException e){
			throw failure("refusal.not_a_recording");
		}
		byte[] gzip=out.toByteArray();

		if(thumbnail == null || gzip[3]!=0) return gzip;
		ByteBuffer framed=ByteBuffer.allocate(gzip.length+6+thumbnail.length).order(ByteOrder.LITTLE_ENDIAN);
		framed.put(gzip,0,10).put(3, (byte) 4);
		framed.putShort((short) (thumbnail.length + 4)).put((byte) 'E').put((byte) (thumbnail.length == 0 ? 'V' : 'T'));
		framed.putShort((short) thumbnail.length).put(thumbnail).put(gzip,10,gzip.length-10);
		return framed.array();
	}

	private static void writeHeader(OutputStream out, JsonObject header) throws IOException {
		if(header == null || !new JsonPrimitive(RowTypes.HEADER).equals(header.get("type"))){
			throw failure("refusal.not_a_recording");
		}
		// Only local recordings need source.account for Studio's account grouping.
		header.remove("source");
		writeLine(out,header.toString());
	}

	private static void writeRow(OutputStream out, String line, Gson gson, boolean includeScreen) throws IOException {
		String type=rowType(line,gson);
		// An unreadable object could be another header or a private row.
		if(RowTypes.HEADER.equals(type) || (type.isEmpty() && line.stripLeading().startsWith("{"))){
			throw failure("refusal.not_a_recording");
		}
		if(RowTypes.MICROPHONE.equals(type) || (type.isEmpty() && line.contains("\"pcm16le\""))
			|| (!includeScreen && SCREEN_ROWS.contains(type))) return;
		writeLine(out,line);
	}

	private static void writeLine(OutputStream out, String line) throws IOException {
		out.write(line.getBytes(UTF_8));
		out.write('\n');
	}

	// Scan framing for consent. Expand motion only for the upload copy.
	static Parts contents(InputStream file, Gson gson) throws IOException {
		var types=new HashSet<String>();
		Predicate<String> scan=line -> {
			String type=rowType(line,gson);
			if(SCREEN_ROWS.contains(type)) types.add("screen");
			if(RowTypes.MICROPHONE.equals(type)) types.add("microphone");
			return types.size()==2;
		};
		try (var source=new BufferedInputStream(new GZIPInputStream(file))){
			if(RawFrames.detected(source)){
				RawFrames.scan(source,scan);
			} else {
				var in=new BufferedReader(new InputStreamReader(source,UTF_8));
				for(String line; (line=in.readLine()) != null; ){
					if(scan.test(line)) break;
				}
			}
		}
		return new Parts(types.contains("screen"), types.contains("microphone"));
	}

	interface Http {
		Answer send(String method, String url, Map<String, String> headers, byte[] body) throws IOException;
	}

	static final class Answer {
		final int status;
		final String body;

		Answer(int status, String body){
			this.status=status;
			this.body=body == null ? "" : body;
		}
	}

	static final int TRIES=3;
	private final Http sender;
	private final Gson gson;
	private final SecureRandom random=new SecureRandom();
	private String device;
	private final Devices devices;
	private volatile boolean connected;

	ClipShare(Http http, Gson gson){ this(http,gson,null); }

	ClipShare(Http http, Gson gson, Devices devices){
		this.sender=http;
		this.gson = gson.newBuilder().setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create();
		this.devices=devices;
		this.device=devices == null ? null : devices.load();
	}

	private Answer patiently(String method, String url, Map<String, String> headers, byte[] body) throws IOException {
		IOException last=null;
		for(int attempt=1; attempt <= TRIES; attempt++){
			if(Thread.currentThread().isInterrupted()) throw new IOException("The upload was stopped.");
			try {
				Answer answer=sender.send(method,url,headers,body);
				if(answer.status<500 || attempt == TRIES) return answer;
				last=new IOException(refusal("",answer.status));
			} catch(IOException e){
				last=new IOException(MESSAGES.getString("offline"), e);

				if(url.endsWith("/complete")) completionAsked=true;
			}
		}
		throw last;
	}
	private boolean completionAsked;
	static final long LINK_MILLIS=7L*24*60*60*1000;

	@AllArgsConstructor
	static final class Link {
		final String url;
		final long expiresAt;
		final String recordingId, ownerKey;
	}

	interface Devices {
		String load();

		void save(String token);
	}

	interface Progress { void at(int percent); }

	@AllArgsConstructor
	private static final class Card {
		final String title, filename;
		final String game = "osrs", source = "runelite-clip";
		final Double durationSeconds;
	}

	private static final class ShareResponse {
		String recordingId;
		JsonElement voiceIncluded;
		String generation, token;
		Long expiresAt;

		// Older servers may omit the flag. Reject a string masquerading as a boolean.
		boolean excludesVoice(){
			if(voiceIncluded == null) return true;
			return voiceIncluded.isJsonPrimitive() && voiceIncluded.getAsJsonPrimitive().isBoolean()
				&& !voiceIncluded.getAsBoolean();
		}
	}

	synchronized Link upload(byte[] file, String title, String fileName, double seconds, boolean includeScreen,
		byte[] thumbnail, Progress progress) throws IOException {
		return upload(file,title,fileName,seconds,includeScreen,thumbnail,progress,false);
	}

	synchronized Link upload(byte[] file, String title, String fileName, double seconds, boolean includeScreen,
		byte[] thumbnail, Progress progress, boolean dink) throws IOException {
		if(file.length==0) throw new IOException("The clip is empty.");
		if (thumbnail != null && thumbnail.length > ClipThumbnail.MAX_BYTES) thumbnail = null;
		file=forUpload(file,gson,includeScreen,thumbnail);
		// The optional gzip timestamp is zero on the upload copy. Mark explicit TV
		// consent before hashing it. Never mark a local file or a party transfer.
		if(dink && thumbnail != null) markDink(file);
		Card card=new Card(clip(title,200), clip(fileName,255),
			Double.isFinite(seconds) && seconds>0 ? seconds : null);
		for(int attempt=0; ; attempt++){
			boolean paired=status().connected;
			try { return upload(card, file, progress, paired, thumbnail != null); }
			catch(ConnectionChanged e){
				if(attempt!=0) throw e;
			}
		}
	}

	private Link upload(Card card, byte[] file, Progress progress, boolean paired, boolean previewEnabled) throws IOException {
		if(paired){
			String id=clientId();
			var target=Map.of("client_id",id,"card",card);
			var archive=begin("archive",target,file);
			ShareResponse shared;
			long expires;
			try {
				shared=asDevice("/media/guest/shares", target, ShareResponse.class);
				if(!archive.recordingId.equals(shared.recordingId) || empty(shared.generation) || empty(shared.token) || !shared.token.matches(ReplayLink.TOKEN)){
					throw failure("unmatched");
				}
				if(!shared.excludesVoice()){
					throw failure("voiceRefused");
				}
				expires=expiry(shared.expiresAt);
			} catch(IOException e){
				try { asDevice("/media/guest/uploads/" + archive.uploadId + "/abort", new Empty(), Empty.class); }
				catch(IOException cleanup){ e.addSuppressed(cleanup); }
				throw e;
			}
			send(archive, file, percent -> progress.at(percent/2));
			var copy=Map.of("recording_id", shared.recordingId, "generation", shared.generation);
			send(begin("share_copy",copy,file), file, percent -> progress.at(50+percent/2));
			progress.at(100);
			return new Link(ReplayLink.share(shared.token), expires, shared.recordingId, null);
		}
		long started=System.currentTimeMillis();
		Guest guest=guest(card,file,progress);
		return new Link(ReplayLink.guest(guest.id, guest.preview, previewEnabled),
			started+LINK_MILLIS, guest.id, guest.owner);
	}

	@AllArgsConstructor
	static final class Guest { final String id, preview, owner; }

	synchronized Guest party(byte[] file) throws IOException {
		if(devices != null || connected) throw failure("guestDevice");
		return guest(new Card("Party replay","party.e4d",null), file, ignored -> { });
	}

	private Guest guest(Card card, byte[] file, Progress progress) throws IOException {
		String preview=token(), owner=token();
		var target=Map.of("client_id", clientId(), "card", card,
			"preview_token_hash", hex(sha256(preview.getBytes(UTF_8))),
			"owner_key_hash", hex(sha256(owner.getBytes(UTF_8))));
		var archive=begin("archive",target,file);
		send(archive,file,progress);
		progress.at(100);
		return new Guest(archive.recordingId, preview, owner);
	}

	private static final class PreviewGrant {
		String recordingId;
		String part;
		Integer expiresIn;
		String url;
		boolean claimed;
		Long expiresAt;
	}

	private PreviewGrant preview(String id, String token) throws IOException {
		var request=Map.of("recording_id", id, "part", "archive", "preview_token", token);
		Answer answer=patiently("POST", API + "/media/guest/read", JSON, bytes(request));
		PreviewGrant grant=read(answer,PreviewGrant.class);
		if(!id.equals(grant.recordingId) || !"archive".equals(grant.part)
			|| grant.expiresIn == null || grant.expiresIn<1 || grant.expiresIn>60 || empty(grant.url)){
			throw failure("previewGrant");
		}
		return grant;
	}

	synchronized String partyRead(Guest guest) throws IOException {
		return preview(guest.id,guest.preview).url;
	}

	static void markDink(byte[] copy){
		ByteBuffer.wrap(copy,4,4).putInt(0x44494e4b);
	}

	// Only the same viewer capability that Dink can already post goes to TV.
	// Never accept a destination from a network response.
	static String tvViewer(String url) {
		if(!url.startsWith(SITE+"/r/") || ReplayLink.read(url)==null) return null;
		String slug=url.substring((SITE+"/r/").length());
		return slug.startsWith("s") || slug.startsWith("p") ? TV + slug : null;
	}

	String submitDink(String url) {
		String watch=tvViewer(url);
		if(watch == null) return null;
		String slug=watch.substring(TV.length());
		try {
			Answer answer=sender.send("POST", TV+"submit", JSON, bytes(Map.of("clip",slug)));
			if((answer.status==202 && "pending".equals(answer.body)) ||
				(answer.status==200 && "ready".equals(answer.body))) return watch;
		} catch(IOException | RuntimeException ignored) { }
		return null;
	}

	String dinkState(String url){
		if(!url.startsWith(TV)) return "off";
		try {
			var answer=sender.send("HEAD",url,Map.of(),null);
			if(answer.status==200 && "ready".equals(answer.body)) return "ready";
			if(answer.status==404 || answer.status==410) return "off";
		} catch(IOException | RuntimeException ignored) { }
		return "pending";
	}

	String previewState(String url) {
		var link = ReplayLink.read(url);
		if (link == null || (link.id != null && !url.startsWith(SITE + "/r/p") && !url.contains("?poster="))) return "still";
		try {
			var answer = sender.send("HEAD", SITE + "/embed" + url.split("#")[0].substring(SITE.length()), Map.of(), null);
			if (answer.status == 404) {
				if ("off".equals(answer.body)) return "off";
				// Distinguish an older site from a missing clip.
				if (url.startsWith(SITE + "/r/") && answer.body.isEmpty()) {
					var feature = sender.send("HEAD", SITE + "/embed/status", Map.of(), null);
					if (feature.status == 404 && feature.body.isEmpty()) return "off";
				}
				return "still";
			}
			if (answer.status == 200 && !answer.body.isEmpty()) return answer.body;
		} catch (IOException | RuntimeException ignored) { }
		return "pending";
	}

	private static final class ShareGrant {
		String recordingId;
		Long expiresAt;
		ShareFile copy;
	}

	private static final class ShareFile { String url; }

	ClipLinks.Kept checkLink(ClipLinks.Kept link) throws IOException {
		var viewer=ReplayLink.read(link.url);
		if(viewer == null) return null;
		try {
			if(viewer.id != null){
				String id=viewer.id;
				if(link.recordingId != null && !id.equals(link.recordingId)) return null;
				PreviewGrant grant=preview(id,viewer.token);
				if(!grant.claimed) return link;
				return link.asShare(id, expiry(grant.expiresAt));
			}
			Answer answer=patiently("GET", API + "/media/shares/" + viewer.token, Map.of(), null);
			ShareGrant grant=read(answer,ShareGrant.class);
			if(empty(grant.recordingId) || (link.recordingId != null && !link.recordingId.equals(grant.recordingId))
				|| grant.copy == null || empty(grant.copy.url)){
				throw failure("shareGrant");
			}
			return link.asShare(grant.recordingId, expiry(grant.expiresAt));
		} catch(Refusal e){
			if(e.status==404 && ("recording_not_found".equals(e.code) || "share_not_found".equals(e.code))
				|| e.status==403 && "preview_not_valid".equals(e.code)){ return null; }
			throw e;
		}
	}

	static final long PERMANENT=java.time.Instant.parse("9999-12-31T00:00:00Z").toEpochMilli();

	private static long expiry(Long seconds) throws IOException {
		if(seconds == null || seconds<1 || seconds > Long.MAX_VALUE/1000){
			throw failure("invalidExpiry");
		}
		return seconds*1000;
	}

	private String clientId(){
		var id=new byte[16];
		random.nextBytes(id);
		return "clip-" + hex(id);
	}

	private String token(){
		var bytes=new byte[32];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	@AllArgsConstructor
	private static final class BeginUpload {
		final String kind;
		final int bytes;
		final String contentSha256;
		final Map<String, ?> target;
	}

	private static final class UploadResponse {
		String status, recordingId, uploadId;
	}

	private static final class SignedPart {
		String url;
		Map<String, String> headers;
	}

	static String storage(String url) throws IOException {
		var parsed=HttpUrl.parse(url);
		if(parsed == null || !parsed.isHttps() || parsed.port()!=443 || !STORAGE_HOSTS.contains(parsed.host())
			|| !parsed.encodedUsername().isEmpty() || !parsed.encodedPassword().isEmpty()){
			throw failure("wrongHost");
		}
		return parsed.toString();
	}

	private static final class Empty {}

	private static final class ConnectionChanged extends IOException {
		ConnectionChanged(){ super(MESSAGES.getString("connectionChanged")); }
	}

	private UploadResponse begin(String kind, Map<String, ?> target, byte[] file) throws IOException {
		boolean archive="archive".equals(kind);
		var begin=new BeginUpload(kind, file.length, archive ? contentHash(file) : null, target);
		UploadResponse begun;
		try { begun=asDevice("/media/guest/uploads", begin, UploadResponse.class); } catch(Refusal e){
			if(archive && ("device_already_connected".equals(e.code) || "device_not_connected".equals(e.code))){
				throw new ConnectionChanged();
			}
			throw e;
		}
		if("already_uploaded".equals(begun.status)) throw failure("linked");
		if(empty(begun.recordingId) || empty(begun.uploadId)) throw new IOException("The upload did not start.");
		return begun;
	}

	private void send(UploadResponse begun, byte[] file, Progress progress) throws IOException {
		String path="/media/guest/uploads/" + begun.uploadId;
		progress.at(0);
		for(int number=1, at=0; at < file.length; number++, at += PART){
			byte[] part=Arrays.copyOfRange(file, at, Math.min(file.length, at+PART));
			var ask=Map.of("part_number", number, "sha256", Base64.getEncoder().encodeToString(sha256(part)));
			SignedPart signed=asDevice(path + "/parts", ask, SignedPart.class);
			if(empty(signed.url)) throw failure("noAddress");
			String address=storage(signed.url);
			Map<String, String> headers=signed.headers == null ? Map.of() : signed.headers;
			Answer stored=patiently("PUT",address,headers,part);
			if(stored.status!=200) throw new IOException("The clip could not be stored (" + stored.status + ").");
			progress.at((int) Math.min(99, 100L*Math.min(file.length, at+PART)/file.length));
		}
		completionAsked=false;
		try { asDevice(path + "/complete", new Empty(), Empty.class); } catch(Refusal e){
			if(!completionAsked || !"upload_not_found".equals(e.code)) throw e;
		}
	}

	synchronized boolean remove(String recordingId, String ownerKey) throws IOException {
		var body=Collections.singletonMap("owner_key",ownerKey);
		Answer answer=patiently("POST", API + "/media/guest/recordings/" + recordingId + "/remove", JSON, bytes(body));
		if(answer.status==404) return false;
		read(answer,Empty.class);
		return true;
	}

	ClipLinks.Kept removeGuestLink(ClipLinks.Kept link) throws IOException {
		if(remove(link.recordingId,link.ownerKey)) return null;
		var visible=checkLink(link);
		if(visible != null && visible.ownerKey != null) throw failure("stillOn");
		return visible;
	}

	@AllArgsConstructor
	static final class Status {
		final boolean connected;
		final long usedBytes, quotaBytes, expiresAt;
	}

	private static final class StatusResponse {
		JsonElement connected;
		Long usedBytes, quotaBytes;
		long expiresAt;
	}

	synchronized Status status() throws IOException {
		StatusResponse status=asDevice("/media/guest/devices/status", new Empty(), StatusResponse.class);
		if(status.connected == null || !status.connected.isJsonPrimitive() || !status.connected.getAsJsonPrimitive().isBoolean()){
			throw failure("noConnection");
		}
		if(status.connected.getAsBoolean() && (status.usedBytes == null || status.quotaBytes == null)){
			throw failure("noQuota");
		}
		connected=status.connected.getAsBoolean();
		return new Status(connected, connected ? status.usedBytes : 0, connected ? status.quotaBytes : 0, status.expiresAt*1000);
	}

	private static final class ConnectResponse { String code; }

	synchronized String connectCode() throws IOException {
		String code=asDevice("/media/guest/devices/connect", new Empty(), ConnectResponse.class).code;
		if(empty(code)) throw new IOException("The service gave no code.");
		return code;
	}

	synchronized void disconnect(){
		device=null;
		connected=false;
		if(devices != null) devices.save(null);
	}

	boolean connected(){ return connected; }

	private static final class DeviceResponse { String deviceToken; }

	private <T> T asDevice(String path, Object body, Class<T> responseType) throws IOException {
		for(int attempt=0; ; attempt++){
			if(device == null){
				Answer created=patiently("POST", API + "/media/guest/devices", JSON, bytes(Map.of("game","osrs")));
				DeviceResponse registration=read(created,DeviceResponse.class);
				if(empty(registration.deviceToken)) throw failure("noKey");
				device=registration.deviceToken;
				connected=false;
				if(devices != null) devices.save(device);
			}
			Map<String, String> headers=new LinkedHashMap<>(JSON);
			headers.put("x-device-token",device);
			Answer answer=patiently("POST", API+path, headers, bytes(body));
			try { return read(answer,responseType); } catch(Refusal e){
				if(answer.status!=403 || attempt!=0 || !"device_not_valid".equals(e.code)) throw e;
				disconnect();
			}
		}
	}

	private static final class ErrorResponse { String error; }

	private static final class Refusal extends IOException {
		final String code;
		final int status;

		Refusal(String code, int status){
			super(refusal(code,status));
			this.code=code;
			this.status=status;
		}
	}

	private <T> T read(Answer answer, Class<T> responseType) throws IOException {
		try {
			if(answer.status!=200){
				ErrorResponse failure=gson.fromJson(answer.body,ErrorResponse.class);
				throw new Refusal(failure == null || failure.error == null ? "" : failure.error, answer.status);
			}
			T response=gson.fromJson(answer.body,responseType);
			if(response != null) return response;
		} catch(JsonParseException e){ /* Report only the HTTP status for an unreadable response. */ }
		throw new Refusal("",answer.status);
	}

	private static IOException failure(String key){ return new IOException(MESSAGES.getString(key)); }

	static String refusal(String code, int status){
		String key="refusal." + ("guest_limit_reached".equals(code) ? "daily_limit_reached" : code);
		if(MESSAGES.containsKey(key)) return MESSAGES.getString(key);
		return "Embertide did not take the clip (" + (code.isEmpty() ? String.valueOf(status) : code) + ").";
	}

	private byte[] bytes(Object object){
		Gson writer=object instanceof BeginUpload && "share_copy".equals(((BeginUpload) object).kind)
			? gson.newBuilder().serializeNulls().create() : gson;
		return writer.toJson(object).getBytes(UTF_8);
	}

	private static String clip(String words, int most){
		return words == null ? "" : words.substring(0, Math.min(most, words.length()));
	}

	private static boolean empty(String value){ return value == null || value.isEmpty(); }

	private static MessageDigest digest(){
		try { return MessageDigest.getInstance("SHA-256"); } catch(NoSuchAlgorithmException e){ throw new IllegalStateException(e); }
	}

	static byte[] sha256(byte[] bytes){ return digest().digest(bytes); }

	static String contentHash(byte[] file) throws IOException {
		try (InputStream text=new GZIPInputStream(new ByteArrayInputStream(file))){
			var digest=digest();
			var buffer=new byte[64*1024];
			for(int read; (read=text.read(buffer))>0; ) digest.update(buffer,0,read);
			return hex(digest.digest());
		}
	}

	static String hex(byte[] bytes) { return okio.ByteString.of(bytes).hex(); }
}
