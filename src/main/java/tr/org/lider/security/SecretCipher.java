package tr.org.lider.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Encrypts secrets kept in the database (service passwords, sensitive task parameters).
 * <p>
 * Stored form: {@code enc:v1:} + Base64(12 byte IV + cipher text + 16 byte GCM tag), AES-256-GCM.
 * The key is derived with HKDF-SHA256 from {@code lider.encryption.key}, or from {@code jwt.secret}
 * when that is not set, so that an installation that only replaces the WAR keeps working.
 * Values without the prefix were written by older versions and are returned as they are.
 */
@Component
public class SecretCipher {

	public static final String PREFIX = "enc:v1:";

	private static final String TRANSFORMATION = "AES/GCM/NoPadding";
	private static final int IV_LENGTH = 12;
	private static final int TAG_BITS = 128;
	private static final byte[] HKDF_SALT = "lider-secret-cipher".getBytes(StandardCharsets.UTF_8);
	private static final byte[] HKDF_INFO = "enc:v1 aes-256-gcm".getBytes(StandardCharsets.UTF_8);

	private final SecureRandom random = new SecureRandom();
	/** first key encrypts; every key is tried in order to decrypt */
	private final List<SecretKey> keys;

	public SecretCipher(@Value("${lider.encryption.key:}") String encryptionKey, @Value("${jwt.secret}") String jwtSecret) {
		List<SecretKey> list = new ArrayList<>();
		if (encryptionKey != null && !encryptionKey.isEmpty()) {
			list.add(deriveKey(encryptionKey));
		}
		list.add(deriveKey(jwtSecret == null ? "" : jwtSecret));
		this.keys = Collections.unmodifiableList(list);
	}

	public static boolean isEncrypted(String value) {
		return value != null && value.startsWith(PREFIX);
	}

	/** @return the stored form; null, an empty value and an already encrypted value are returned unchanged */
	public String encrypt(String plain) {
		if (plain == null || plain.isEmpty() || isEncrypted(plain)) {
			return plain;
		}
		try {
			byte[] iv = new byte[IV_LENGTH];
			random.nextBytes(iv);
			Cipher cipher = Cipher.getInstance(TRANSFORMATION);
			cipher.init(Cipher.ENCRYPT_MODE, keys.get(0), new GCMParameterSpec(TAG_BITS, iv));
			byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
			byte[] payload = ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array();
			return PREFIX + Base64.getEncoder().encodeToString(payload);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Secret could not be encrypted", e);
		}
	}

	/**
	 * @return the plain value; a value without the prefix is returned unchanged
	 * @throws UndecryptableSecretException when no key of this installation opens the value
	 */
	public String decrypt(String stored) {
		if (!isEncrypted(stored)) {
			return stored;
		}
		byte[] payload;
		try {
			payload = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
		} catch (IllegalArgumentException e) {
			throw new UndecryptableSecretException("Encrypted secret is not valid Base64");
		}
		if (payload.length < IV_LENGTH + TAG_BITS / 8) {
			throw new UndecryptableSecretException("Encrypted secret is too short");
		}
		for (SecretKey key : keys) {
			try {
				Cipher cipher = Cipher.getInstance(TRANSFORMATION);
				cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, payload, 0, IV_LENGTH));
				byte[] plain = cipher.doFinal(payload, IV_LENGTH, payload.length - IV_LENGTH);
				return new String(plain, StandardCharsets.UTF_8);
			} catch (GeneralSecurityException e) {
				// not this key, or the value was changed: try the next key
			}
		}
		throw new UndecryptableSecretException(
				"Encrypted secret could not be opened with lider.encryption.key or jwt.secret of this installation");
	}

	/** HKDF-SHA256 (RFC 5869) with a fixed salt and info, 32 byte output */
	private static SecretKey deriveKey(String secret) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(HKDF_SALT, "HmacSHA256"));
			byte[] prk = mac.doFinal(secret.getBytes(StandardCharsets.UTF_8));
			mac.init(new SecretKeySpec(prk, "HmacSHA256"));
			mac.update(HKDF_INFO);
			mac.update((byte) 1);
			return new SecretKeySpec(mac.doFinal(), "AES");
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Encryption key could not be derived", e);
		}
	}

	public static class UndecryptableSecretException extends IllegalStateException {

		private static final long serialVersionUID = 1L;

		public UndecryptableSecretException(String message) {
			super(message);
		}
	}
}
