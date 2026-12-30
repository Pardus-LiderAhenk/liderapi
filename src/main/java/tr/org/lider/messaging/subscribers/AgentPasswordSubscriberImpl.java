package tr.org.lider.messaging.subscribers;

import java.util.Date;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.messaging.messages.AgentPasswordMessageImpl;
import tr.org.lider.messaging.messages.AgentPasswordResponseMessageImpl;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.utils.SensitiveDataMasker;

/**
 * ahenk 2.0.4 and older made the password of the XMPP and LDAP account of the agent from the MAC address of the
 * machine (ZA-26122214001). ahenk 2.1.0 and later send a new random one over the session they opened with the
 * old one: Lider writes it to the LDAP entry of the sender, which ejabberd and sssd check, and answers. The new
 * password is never logged.
 */
@Component
public class AgentPasswordSubscriberImpl {

	private static final Logger logger = LoggerFactory.getLogger(AgentPasswordSubscriberImpl.class);

	/** Long, and only characters ahenk.conf and sssd.conf take as they are. */
	private static final Pattern ACCEPTED = Pattern.compile("[A-Za-z0-9._~-]{32,128}");

	private static final Pattern UUID_FORM = Pattern
			.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

	@Autowired
	private LDAPServiceImpl ldapService;

	@Autowired
	private ConfigurationService configurationService;

	@Autowired
	private AgentRepository agentRepository;

	/**
	 * @return the answer to the sender, or null when the sender is not a registered agent (it gets no answer)
	 */
	public AgentPasswordResponseMessageImpl messageReceived(AgentPasswordMessageImpl message) {
		AgentImpl agent = RegisteredAgentVerifier.registeredAgent(message.getFrom(),
				configurationService.getXmppServiceName(), agentRepository);
		if (agent == null) {
			logger.warn("Password change rejected, sender is not a registered agent. From: {}", message.getFrom());
			return null;
		}
		String password = message.getPassword();
		if (!isStrong(password)) {
			logger.warn("Password change of agent {} rejected, the new password is not a long random one",
					agent.getJid());
			return answer(message, AgentPasswordResponseMessageImpl.STATUS_ERROR);
		}
		try {
			ldapService.replaceAttributeAsAdmin(agent.getDn(), "userPassword", AgentPasswordStorage.ldapValue(password));
		} catch (Exception e) {
			logger.error("Password of agent {} could not be changed in LDAP: {}", agent.getJid(), reason(e, password));
			return answer(message, AgentPasswordResponseMessageImpl.STATUS_ERROR);
		}
		try {
			agentRepository.updatePassword(agent.getId(), AgentPasswordStorage.recordValue(password));
		} catch (Exception e) {
			// LDAP is what the agent logs in with: it must take the password LDAP now has
			logger.error("LDAP took the new password of agent {}, its record could not be updated: {}", agent.getJid(),
					reason(e, password));
		}
		logger.info("Password of agent {} changed", agent.getJid());
		return answer(message, AgentPasswordResponseMessageImpl.STATUS_SUCCESS);
	}

	/**
	 * Agents of ahenk 2.0.4 and older keep the password made from the MAC address until they run ahenk 2.1.0 or
	 * later.
	 */
	@EventListener(ApplicationReadyEvent.class)
	public void logAgentsWithMacDerivedPasswords() {
		try {
			long count = agentRepository.countMacDerivedPasswords();
			if (count > 0) {
				logger.warn("{} agents still use the password ahenk 2.0.4 and older made from the MAC address. "
						+ "ahenk 2.1.0 and later change it by itself (ZA-26122214001).", count);
			}
		} catch (Exception e) {
			logger.warn("Agents with a password made from the MAC address could not be counted: {}", e.getMessage());
		}
	}

	static boolean isStrong(String password) {
		if (password == null || !ACCEPTED.matcher(password).matches()) {
			return false;
		}
		// a UUID that is not random (version 4) is made from a name, a MAC address or the time
		return !UUID_FORM.matcher(password).matches() || password.charAt(14) == '4';
	}

	private static AgentPasswordResponseMessageImpl answer(AgentPasswordMessageImpl message, String status) {
		return new AgentPasswordResponseMessageImpl(message.getFrom(), status, message.getRequestId(), new Date());
	}

	private static String reason(Exception e, String password) {
		return e.getClass().getSimpleName() + " " + String.valueOf(e.getMessage()).replace(password, SensitiveDataMasker.MASK);
	}
}
