package tr.org.lider.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Base64;

import org.junit.jupiter.api.Test;

class SecretCipherTest {

    private static final String JWT_SECRET = "jwt-secret-of-the-installation";
    private static final String KEY = "encryption-key-from-lider-properties";

    private final SecretCipher jwtOnly = new SecretCipher("", JWT_SECRET);
    private final SecretCipher withKey = new SecretCipher(KEY, JWT_SECRET);

    @Test
    void roundTrip_turkishAndSymbols() {
        String plain = "ğüşıöçĞÜŞİÖÇ ' \" $ ` \\ {} ;|& parola";
        assertEquals(plain, jwtOnly.decrypt(jwtOnly.encrypt(plain)));
        assertEquals(plain, withKey.decrypt(withKey.encrypt(plain)));
    }

    @Test
    void encrypt_usesDocumentedFormat() {
        String stored = withKey.encrypt("abc");
        assertTrue(stored.startsWith("enc:v1:"));
        byte[] payload = Base64.getDecoder().decode(stored.substring("enc:v1:".length()));
        // 12 byte IV + 3 byte cipher text + 16 byte tag
        assertEquals(12 + 3 + 16, payload.length);
    }

    @Test
    void encrypt_isDifferentEachTime() {
        String first = withKey.encrypt("LabParola1");
        String second = withKey.encrypt("LabParola1");
        assertNotEquals(first, second);
        assertFalse(first.contains("LabParola1"));
    }

    @Test
    void encrypt_nullAndEmptyAreUnchanged() {
        assertNull(withKey.encrypt(null));
        assertEquals("", withKey.encrypt(""));
        assertNull(withKey.decrypt(null));
        assertEquals("", withKey.decrypt(""));
    }

    @Test
    void encrypt_isIdempotent() {
        String stored = withKey.encrypt("LabParola1");
        assertSame(stored, withKey.encrypt(stored));
        assertEquals("LabParola1", withKey.decrypt(withKey.encrypt(stored)));
    }

    @Test
    void decrypt_plainLegacyValueIsReturned() {
        assertEquals("LabParola1", withKey.decrypt("LabParola1"));
        assertEquals("enc:v2:not-ours", withKey.decrypt("enc:v2:not-ours"));
    }

    @Test
    void decrypt_tamperedValueThrows() {
        String stored = withKey.encrypt("LabParola1");
        byte[] payload = Base64.getDecoder().decode(stored.substring("enc:v1:".length()));
        payload[payload.length - 1] ^= 1;
        String tampered = "enc:v1:" + Base64.getEncoder().encodeToString(payload);
        assertThrows(SecretCipher.UndecryptableSecretException.class, () -> withKey.decrypt(tampered));
        assertThrows(SecretCipher.UndecryptableSecretException.class, () -> withKey.decrypt("enc:v1:not base64!"));
        assertThrows(SecretCipher.UndecryptableSecretException.class, () -> withKey.decrypt("enc:v1:AAAA"));
    }

    @Test
    void decrypt_withAnotherInstallationsSecretThrows() {
        SecretCipher other = new SecretCipher("", "jwt-secret-of-another-installation");
        String stored = jwtOnly.encrypt("LabParola1");
        assertThrows(SecretCipher.UndecryptableSecretException.class, () -> other.decrypt(stored));
    }

    @Test
    void decrypt_fallsBackToJwtDerivedKey() {
        // values written before lider.encryption.key was added to lider.properties
        String written = jwtOnly.encrypt("LabParola1");
        assertEquals("LabParola1", withKey.decrypt(written));
        // new values use the configured key
        String rewritten = withKey.encrypt("LabParola1");
        assertThrows(SecretCipher.UndecryptableSecretException.class, () -> jwtOnly.decrypt(rewritten));
    }

    /**
     * Values made with another implementation (Python cryptography: HKDF-SHA256, AES-256-GCM, fixed IV).
     * If the key derivation or the format changes, values already in databases can no longer be read.
     */
    @Test
    void decrypt_knownValuesOfVersion1() {
        assertEquals("LabParola1 ğüş",
                jwtOnly.decrypt("enc:v1:AAECAwQFBgcICQoLR6CaoptOycR9bk6R/mQyz97HfYt6jO8SM2skUwMlq3VO"));
        assertEquals("Lider sunucu'5",
                withKey.decrypt("enc:v1:AAECAwQFBgcICQoLQC3H79P5+rr+8/Ls+IqkRg/ogt6YwAoFLypRiiBV"));
    }

    @Test
    void isEncrypted_onlyForOurPrefix() {
        assertTrue(SecretCipher.isEncrypted(withKey.encrypt("x")));
        assertFalse(SecretCipher.isEncrypted("LabParola1"));
        assertFalse(SecretCipher.isEncrypted(null));
        assertFalse(SecretCipher.isEncrypted(""));
    }
}
