package tr.org.lider.security;

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tr.org.lider.security.SecretCipher.UndecryptableSecretException;
import tr.org.lider.utils.SensitiveDataMasker;

/**
 * Keeps task parameters that hold a password or another secret encrypted in the database.
 * Parameters without a secret stay plain JSON, so most tasks can still be read in the database.
 * Plain JSON written by older versions is read as it is. Hibernate gets this converter from
 * Spring, so the cipher is injected.
 */
@Component
@Converter
public class EncryptedBlobConverter implements AttributeConverter<byte[], byte[]> {

	private static final Logger logger = LoggerFactory.getLogger(EncryptedBlobConverter.class);

	private final SecretCipher cipher;
	private final boolean enabled;

	public EncryptedBlobConverter(SecretCipher cipher, @Value("${lider.encryption.enabled:true}") boolean enabled) {
		this.cipher = cipher;
		this.enabled = enabled;
	}

	@Override
	public byte[] convertToDatabaseColumn(byte[] attribute) {
		if (attribute == null || !enabled) {
			return attribute;
		}
		String text = new String(attribute, StandardCharsets.UTF_8);
		if (SecretCipher.isEncrypted(text) || SensitiveDataMasker.mask(attribute) == attribute) {
			return attribute;
		}
		return cipher.encrypt(text).getBytes(StandardCharsets.UTF_8);
	}

	@Override
	public byte[] convertToEntityAttribute(byte[] dbData) {
		if (dbData == null) {
			return null;
		}
		String text = new String(dbData, StandardCharsets.UTF_8);
		if (!SecretCipher.isEncrypted(text)) {
			return dbData;
		}
		try {
			return cipher.decrypt(text).getBytes(StandardCharsets.UTF_8);
		} catch (UndecryptableSecretException e) {
			// kept as it is: saving the entity again does not lose it, and the parameters cannot be read
			logger.error("Task parameters could not be decrypted: {}. lider.encryption.key or jwt.secret in "
					+ "/etc/lider/lider.properties may have changed.", e.getMessage());
			return dbData;
		}
	}
}
