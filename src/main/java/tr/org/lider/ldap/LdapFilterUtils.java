package tr.org.lider.ldap;

import org.springframework.ldap.support.LdapEncoder;

/**
 * RFC 4515 LDAP filter assertion-value escaping.
 */
public final class LdapFilterUtils {

	private LdapFilterUtils() {
	}

	public static String escape(String value) {
		if (value == null) {
			return "";
		}
		return LdapEncoder.filterEncode(value);
	}
}
