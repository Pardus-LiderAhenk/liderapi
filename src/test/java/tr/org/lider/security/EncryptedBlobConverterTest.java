package tr.org.lider.security;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class EncryptedBlobConverterTest {

    private static final String JWT_SECRET = "jwt-secret-of-the-installation";
    /** a task of the local-user plugin, as the console sends it */
    private static final String WITH_PASSWORD = "{\"username\":\"deneme\",\"password\":\"Gizli Parola'1\",\"home\":\"/home/deneme\"}";
    private static final String WITHOUT_SECRET = "{\"packageName\":\"bash\",\"packageVersion\":\"\"}";

    private final SecretCipher cipher = new SecretCipher("", JWT_SECRET);
    private final EncryptedBlobConverter converter = new EncryptedBlobConverter(cipher, true);

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    void roundTrip() {
        byte[] stored = converter.convertToDatabaseColumn(bytes(WITH_PASSWORD));
        assertTrue(text(stored).startsWith("enc:v1:"));
        assertFalse(text(stored).contains("Gizli"));
        assertArrayEquals(bytes(WITH_PASSWORD), converter.convertToEntityAttribute(stored));
    }

    @Test
    void legacyJsonBytesAreReadable() {
        byte[] legacy = bytes(WITH_PASSWORD);
        assertSame(legacy, converter.convertToEntityAttribute(legacy));
    }

    @Test
    void taskWithoutSecretKeysStaysPlain() {
        byte[] plain = bytes(WITHOUT_SECRET);
        assertSame(plain, converter.convertToDatabaseColumn(plain));
        byte[] emptyPassword = bytes("{\"username\":\"deneme\",\"password\":\"\"}");
        assertSame(emptyPassword, converter.convertToDatabaseColumn(emptyPassword));
    }

    @Test
    void nullStaysNull() {
        assertNull(converter.convertToDatabaseColumn(null));
        assertNull(converter.convertToEntityAttribute(null));
    }

    @Test
    void encryptedValueIsNotEncryptedAgain() {
        byte[] stored = converter.convertToDatabaseColumn(bytes(WITH_PASSWORD));
        assertSame(stored, converter.convertToDatabaseColumn(stored));
    }

    @Test
    void undecryptableValueIsKeptAsItIs() {
        byte[] foreign = new EncryptedBlobConverter(new SecretCipher("", "jwt-secret-of-another-installation"), true)
                .convertToDatabaseColumn(bytes(WITH_PASSWORD));
        assertSame(foreign, converter.convertToEntityAttribute(foreign));
    }

    @Test
    void encryptionDisabled_storesPlainAndStillReadsEncrypted() {
        EncryptedBlobConverter disabled = new EncryptedBlobConverter(cipher, false);
        byte[] plain = bytes(WITH_PASSWORD);
        assertSame(plain, disabled.convertToDatabaseColumn(plain));
        byte[] stored = converter.convertToDatabaseColumn(plain);
        assertArrayEquals(plain, disabled.convertToEntityAttribute(stored));
    }
}
