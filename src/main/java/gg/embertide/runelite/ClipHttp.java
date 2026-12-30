package gg.embertide.runelite;

import java.io.IOException;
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
