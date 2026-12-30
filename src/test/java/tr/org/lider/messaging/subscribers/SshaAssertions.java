package tr.org.lider.messaging.subscribers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;

/** Checks an LDAP userPassword value the way OpenLDAP checks {SSHA}: SHA-1 of the password and the salt, then the salt. */
final class SshaAssertions {

	private static final int SHA1_LENGTH = 20;

	private SshaAssertions() {
	}

	static boolean isSshaOf(String value, String password) {
		if (value == null || !value.startsWith("{SSHA}")) {
			return false;
		}
		byte[] digestAndSalt = Base64.getDecoder().decode(value.substring("{SSHA}".length()));
		if (digestAndSalt.length < SHA1_LENGTH + 4) {
			return false;
		}
		try {
			MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
			sha1.update(password.getBytes(StandardCharsets.UTF_8));
			sha1.update(digestAndSalt, SHA1_LENGTH, digestAndSalt.length - SHA1_LENGTH);
			return MessageDigest.isEqual(sha1.digest(), Arrays.copyOf(digestAndSalt, SHA1_LENGTH));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
