package tr.org.lider.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import tr.org.lider.security.AgentFileGrant.Operation;

/**
 * Signs the file tokens Lider gives to agents instead of the file server
 * account: base64url(payload) + "." + base64url(HMAC-SHA256 of the first part).
 * The payload holds only the grant, so a token lets its holder copy the file
 * of one task and nothing else.
 */
@Service
public class AgentFileTokenService {

	private static final byte[] HKDF_SALT = "lider-agent-file-token".getBytes(StandardCharsets.UTF_8);
	private static final byte[] HKDF_INFO = "agent-file-token v1 hmac-sha256".getBytes(StandardCharsets.UTF_8);
	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

	private final ObjectMapper mapper = new ObjectMapper();
	private final Clock clock;
	/** first key signs; every key is tried to verify, as SecretCipher does */
	private final List<SecretKeySpec> keys;

	@Autowired
	public AgentFileTokenService(@Value("${lider.encryption.key:}") String encryptionKey,
			@Value("${jwt.secret}") String jwtSecret) {
		this(encryptionKey, jwtSecret, Clock.systemUTC());
	}

	public AgentFileTokenService(String encryptionKey, String jwtSecret, Clock clock) {
		List<SecretKeySpec> list = new ArrayList<>();
		if (encryptionKey != null && !encryptionKey.isEmpty()) {
			list.add(deriveKey(encryptionKey));
		}
		list.add(deriveKey(jwtSecret == null ? "" : jwtSecret));
		this.keys = Collections.unmodifiableList(list);
		this.clock = clock;
	}

	public String issue(AgentFileGrant grant) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("a", grant.agentUid());
		payload.put("t", grant.taskId());
		payload.put("o", grant.operation().name());
		payload.put("e", grant.expiresAt());
		try {
			String encoded = ENCODER.encodeToString(mapper.writeValueAsBytes(payload));
			return encoded + "." + ENCODER.encodeToString(sign(keys.get(0), encoded));
		} catch (Exception e) {
			throw new IllegalStateException("File token could not be made", e);
		}
	}

	/**
	 * The grant of a token signed by this installation that has not expired;
	 * empty for any other value.
	 */
	public Optional<AgentFileGrant> verify(String token) {
		if (token == null) {
			return Optional.empty();
		}
		int dot = token.indexOf('.');
		if (dot <= 0 || dot != token.lastIndexOf('.') || dot == token.length() - 1) {
			return Optional.empty();
		}
		String encoded = token.substring(0, dot);
		try {
			byte[] signature = DECODER.decode(token.substring(dot + 1));
			boolean signed = false;
			for (SecretKeySpec key : keys) {
				signed |= MessageDigest.isEqual(sign(key, encoded), signature);
			}
			if (!signed) {
				return Optional.empty();
			}
			JsonNode payload = mapper.readTree(DECODER.decode(encoded));
			AgentFileGrant grant = new AgentFileGrant(payload.get("a").asText(), payload.get("t").asLong(),
					Operation.valueOf(payload.get("o").asText()), payload.get("e").asLong());
			if (!grant.scheduled() && clock.instant().getEpochSecond() > grant.expiresAt()) {
				return Optional.empty();
			}
			return Optional.of(grant);
		} catch (Exception e) {
			return Optional.empty();
		}
	}

	private static byte[] sign(SecretKeySpec key, String encoded) throws GeneralSecurityException {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(key);
		return mac.doFinal(encoded.getBytes(StandardCharsets.US_ASCII));
	}

	/** HKDF-SHA256 (RFC 5869) with its own salt and info, so the key differs from that of SecretCipher */
	private static SecretKeySpec deriveKey(String secret) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(HKDF_SALT, "HmacSHA256"));
			byte[] prk = mac.doFinal(secret.getBytes(StandardCharsets.UTF_8));
			mac.init(new SecretKeySpec(prk, "HmacSHA256"));
			mac.update(HKDF_INFO);
			mac.update((byte) 1);
			return new SecretKeySpec(mac.doFinal(), "HmacSHA256");
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("File token key could not be derived", e);
		}
	}
}
