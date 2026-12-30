package gg.embertide.runelite;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import okhttp3.*;

// Clip requests use explicit credentials. Never cache responses or follow a redirect.
final class ClipHttp implements ClipShare.Http {
	private final OkHttpClient direct;

	@Inject
	ClipHttp(OkHttpClient client){
		direct=client.newBuilder().cookieJar(CookieJar.NO_COOKIES).cache(null)
			.followRedirects(false).followSslRedirects(false).build();
	}

	// User-supplied webhook destinations must also be isolated from client credentials and logging.
	OkHttpClient webhooks(){
		var builder=direct.newBuilder();
		builder.interceptors().clear();
		builder.networkInterceptors().clear();
		return builder.eventListener(EventListener.NONE).dispatcher(new Dispatcher()).connectionPool(new ConnectionPool())
			.proxy(Proxy.NO_PROXY).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
			.retryOnConnectionFailure(false).callTimeout(10,TimeUnit.SECONDS).connectTimeout(5,TimeUnit.SECONDS)
			.readTimeout(5,TimeUnit.SECONDS).writeTimeout(5,TimeUnit.SECONDS)
			.dns(host -> publicAddresses(Dns.SYSTEM.lookup(host))).build();
	}

	static List<InetAddress> publicAddresses(List<InetAddress> addresses) throws UnknownHostException {
		if(addresses.isEmpty()) throw new UnknownHostException();
		for(var address : addresses){
			var bytes=address.getAddress();
			int first=bytes[0] & 255, second=bytes[1] & 255, third=bytes[2] & 255;
			if(bytes.length==4){
				if(address.isSiteLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
					|| first==0 || first>=224 || (first==100 && second>=64 && second<128)
					|| (first==192 && ((second==0 && (third==0 || third==2)) || (second==88 && third==99)))
					|| (first==198 && (second==18 || second==19 || (second==51 && third==100)))
					|| (first==203 && second==0 && third==113)) throw new UnknownHostException();
			}

			else if(first<0x20 || first>0x3f || (first==0x20 && second==2)
				|| (first==0x20 && second==1 && (third<2 || (third==0xd && (bytes[3] & 255)==0xb8)))
				|| (first==0x3f && second==0xff && third<16)) throw new UnknownHostException();
		}
		return addresses;
	}

	Response download(Request request) throws IOException {
		var call=direct.newCall(request);
		call.timeout().timeout(45,TimeUnit.SECONDS);
		return call.execute();
	}

	@Override
	public ClipShare.Answer send(String method, String url, Map<String,String> headers, byte[] body) throws IOException {
		var request=new Request.Builder().url(url).headers(Headers.of(headers))
			.method(method,body==null ? null : RequestBody.create(null,body));
		var call=direct.newCall(request.build());
		boolean preview="HEAD".equals(method);
		if(preview) call.timeout().timeout(4,TimeUnit.SECONDS);
		try(Response response=call.execute()){
			var answer=response.body();
			return new ClipShare.Answer(response.code(),preview ? response.header("X-Clip-Preview")
				: answer==null ? "" : answer.string());
		}
	}
}
