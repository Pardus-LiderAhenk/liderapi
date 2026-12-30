package tr.org.lider.services;

import java.util.ArrayList;
import java.util.List;

import org.apache.directory.api.ldap.model.entry.Attribute;
import org.apache.directory.api.ldap.model.entry.Entry;
import org.apache.directory.api.ldap.model.entry.Modification;
import org.apache.directory.api.ldap.model.entry.Value;
import org.apache.directory.api.ldap.model.message.ModifyRequest;
import org.apache.directory.api.ldap.model.message.ModifyRequestImpl;
import org.apache.directory.api.ldap.model.message.ModifyResponse;
import org.apache.directory.api.ldap.model.message.ResultCodeEnum;
import org.apache.directory.api.ldap.model.name.Dn;
import org.apache.directory.ldap.client.api.LdapConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.OlcAccessHardening;

/**
 * Replaces the "to * by self write" LDAP rule of older installations once after startup.
 * A failure is logged and does not stop the application.
 */
@Service
public class LdapAclHardeningService {

	private static final Logger logger = LoggerFactory.getLogger(LdapAclHardeningService.class);

	static final String CONFIG_DN = "olcDatabase={1}mdb,cn=config";

	@Autowired
	private LDAPServiceImpl ldapService;

	@Autowired
	private ConfigurationService configurationService;

	@EventListener(ApplicationReadyEvent.class)
	public void hardenOnStartup() {
		Thread thread = new Thread(this::harden, "ldap-acl-hardening");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * @return number of modifications sent, -1 when the rules could not be checked or changed
	 */
	int harden() {
		try {
			return hardenAccessRules();
		} catch (Exception e) {
			logger.warn("LDAP access rules could not be checked or changed: {}. "
					+ "Run 'lider-guvenlik-yukseltme.sh ldap-acl' on the LDAP server.", e.getMessage());
			return -1;
		}
	}

	private int hardenAccessRules() throws Exception {
		String adminGroupDn = "cn=adminGroups," + configurationService.getUserGroupLdapBaseDn();
		LdapConnection connection = ldapService.openConfigConnection();
		try {
			List<String> rules = readRules(connection.lookup(CONFIG_DN, OlcAccessHardening.ATTRIBUTE));
			for (String rule : OlcAccessHardening.unmanagedSelfWriteRules(rules)) {
				logger.warn("LDAP access rule lets users write their own entry and was changed by hand, "
						+ "so it is not replaced automatically: {}", rule);
			}

			List<Modification> modifications = OlcAccessHardening.plan(rules, adminGroupDn);
			if (modifications.isEmpty()) {
				return 0;
			}
			logger.info("Replacing the LDAP access rule that lets users write their own entry. Previous rules: {}", rules);

			ModifyRequest request = new ModifyRequestImpl();
			request.setName(new Dn(CONFIG_DN));
			for (Modification modification : modifications) {
				request.addModification(modification);
			}
			ModifyResponse response = connection.modify(request);
			ResultCodeEnum result = response.getLdapResult().getResultCode();
			if (result != ResultCodeEnum.SUCCESS) {
				throw new IllegalStateException("LDAP server refused the change: " + result + " "
						+ response.getLdapResult().getDiagnosticMessage());
			}
			logger.info("LDAP access rules were hardened, users can no longer change their own roles");
			return modifications.size();
		} finally {
			connection.close();
		}
	}

	private static List<String> readRules(Entry entry) throws Exception {
		List<String> rules = new ArrayList<>();
		Attribute attribute = entry == null ? null : entry.get(OlcAccessHardening.ATTRIBUTE);
		if (attribute != null) {
			for (Value<?> value : attribute) {
				rules.add(value.getString());
			}
		}
		return rules;
	}
}
