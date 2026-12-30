package tr.org.lider.messaging.subscribers;

import java.util.ArrayList;
import java.util.List;

import org.apache.directory.api.ldap.model.exception.LdapException;

import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.ldap.LdapFilterUtils;
import tr.org.lider.ldap.LdapSearchFilterAttribute;
import tr.org.lider.ldap.SearchFilterEnum;
import tr.org.lider.services.ConfigurationService;

/**
 * Finds the LDAP entry a registration message is about. Users have the same uid attribute as agents and the
 * name comes from the message body: without the object classes of agents, a message with the name of a user
 * changes the password of that user or deletes the user.
 */
final class AgentEntryFinder {

	private AgentEntryFinder() {
	}

	/** The entry of the agent with this name, null when there is none. Never the entry of a user. */
	static LdapEntry findAgent(String jid, LDAPServiceImpl ldapService, ConfigurationService configurationService)
			throws LdapException {
		String jidAttribute = configurationService.getAgentLdapJidAttribute();
		List<LdapSearchFilterAttribute> filter = new ArrayList<>();
		filter.add(new LdapSearchFilterAttribute(jidAttribute, LdapFilterUtils.escape(jid), SearchFilterEnum.EQ));
		for (String objectClass : configurationService.getAgentLdapObjectClasses().split(",")) {
			filter.add(new LdapSearchFilterAttribute("objectClass", objectClass.trim(), SearchFilterEnum.EQ));
		}
		List<LdapEntry> entries = ldapService.search(filter, new String[] { jidAttribute, "objectClass" });
		return entries == null || entries.isEmpty() ? null : entries.get(0);
	}

	/**
	 * Whether any entry has this name. Asked when there is no agent with it: a new agent entry would then share
	 * its uid with a user, and searches by uid could take one for the other.
	 */
	static boolean isNameTaken(String jid, LDAPServiceImpl ldapService, ConfigurationService configurationService)
			throws LdapException {
		String jidAttribute = configurationService.getAgentLdapJidAttribute();
		List<LdapEntry> entries = ldapService.search(jidAttribute, LdapFilterUtils.escape(jid),
				new String[] { jidAttribute });
		return entries != null && !entries.isEmpty();
	}
}
