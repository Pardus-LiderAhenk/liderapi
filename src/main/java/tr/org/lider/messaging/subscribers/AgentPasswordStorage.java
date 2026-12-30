package tr.org.lider.messaging.subscribers;

import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

import tr.org.lider.ldap.LDAPServiceImpl;

/**
 * What Lider keeps of an agent's password (ZA-26122214001).
 *
 * LDAP keeps a salted SHA-1 digest. OpenLDAP checks {SSHA} by itself, so ejabberd and sssd, which bind with the
 * password, carry on as before and no OpenLDAP module is needed.
 *
 * The agent record keeps no password, except the one ahenk 2.0.4 and older make from the MAC address: anyone can
 * compute that one from the MAC addresses kept in the same record, and Lider counts at startup the agents that still
 * use it ({@code AgentRepository.countMacDerivedPasswords}).
 */
final class AgentPasswordStorage {

	private static final Pattern MADE_FROM_MAC = Pattern
			.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-3[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}");

	private AgentPasswordStorage() {
	}

	static String ldapValue(String password) throws NoSuchAlgorithmException {
		return LDAPServiceImpl.generateSSHA(password.getBytes(StandardCharsets.UTF_8));
	}

	static String recordValue(String password) {
		return password != null && MADE_FROM_MAC.matcher(password).matches() ? password : "";
	}
}
