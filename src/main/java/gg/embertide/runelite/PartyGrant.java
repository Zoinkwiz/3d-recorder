package gg.embertide.runelite;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

final class PartyGrant {
	private static final SecureRandom RANDOM = new SecureRandom();
	private final KeyPair pair;

	PartyGrant() throws GeneralSecurityException { pair = KeyPairGenerator.getInstance("X25519").generateKeyPair(); }

	String publicKey() { return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()); }

	private Cipher cipher(int mode, String peer, String context, byte[] nonce) throws GeneralSecurityException {
		if (peer == null || peer.length() > 80) throw new GeneralSecurityException();
		var other = KeyFactory.getInstance("X25519").generatePublic(
			new X509EncodedKeySpec(Base64.getDecoder().decode(peer)));
		var exchange = KeyAgreement.getInstance("X25519");
		exchange.init(pair.getPrivate());
		exchange.doPhase(other, true);

		var mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(nonce, "HmacSHA256"));
		byte[] secret = exchange.generateSecret();
		byte[] prk = mac.doFinal(secret);
		Arrays.fill(secret, (byte) 0);
		mac.init(new SecretKeySpec(prk, "HmacSHA256"));
		Arrays.fill(prk, (byte) 0);
		mac.update(("embertide-party-v1/" + context).getBytes(StandardCharsets.US_ASCII));
		boolean send = mode == Cipher.ENCRYPT_MODE;
		mac.update((send ? pair.getPublic() : other).getEncoded());
		mac.update((send ? other : pair.getPublic()).getEncoded());
		byte[] key = mac.doFinal(new byte[]{1});
		var cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
		Arrays.fill(key, (byte) 0);
		return cipher;
	}

	String seal(String peer, String context, String grant) throws GeneralSecurityException {
		var nonce = new byte[12];
		RANDOM.nextBytes(nonce);
		byte[] body = cipher(Cipher.ENCRYPT_MODE, peer, context, nonce).doFinal(grant.getBytes(StandardCharsets.UTF_8));
		var packet = Arrays.copyOf(nonce, nonce.length + body.length);
		System.arraycopy(body, 0, packet, nonce.length, body.length);
		return Base64.getEncoder().encodeToString(packet);
	}

	String open(String peer, String context, String packet) throws GeneralSecurityException {
		if (packet == null || packet.length() > 4096) throw new GeneralSecurityException();
		var body = Base64.getDecoder().decode(packet);
		if (body.length < 29) throw new GeneralSecurityException();
		return new String(cipher(Cipher.DECRYPT_MODE, peer, context, Arrays.copyOf(body, 12))
			.doFinal(body, 12, body.length - 12), StandardCharsets.UTF_8);
	}
}
