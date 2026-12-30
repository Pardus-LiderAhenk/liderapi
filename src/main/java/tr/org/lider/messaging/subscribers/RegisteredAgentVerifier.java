package tr.org.lider.messaging.subscribers;

import java.util.List;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.repositories.AgentRepository;

/**
 * Agent messages that change something on Lider are taken only from agents of this XMPP service that are
 * registered on Lider: anonymous login is open on the XMPP server for the registration (ZA-26122417001).
 */
public final class RegisteredAgentVerifier {

	private RegisteredAgentVerifier() {
	}

	/**
	 * The name part of the sender if it is an address of this XMPP service, otherwise null. The resource part
	 * and the case of the domain do not matter.
	 */
	public static String agentName(String from, String serviceName) {
		if (from == null) {
			return null;
		}
		int at = from.indexOf('@');
		if (at <= 0) {
			return null;
		}
		String uid = from.substring(0, at);
		String domain = from.substring(at + 1);
		int slash = domain.indexOf('/');
		if (slash >= 0) {
			domain = domain.substring(0, slash);
		}
		if (domain.isEmpty() || serviceName == null || !domain.equalsIgnoreCase(serviceName.trim())) {
			return null;
		}
		return uid;
	}

	/** The record of the registered agent that sent the message, otherwise null. */
	public static AgentImpl registeredAgent(String from, String serviceName, AgentRepository agentRepository) {
		String uid = agentName(from, serviceName);
		if (uid == null) {
			return null;
		}
		List<AgentImpl> agents = agentRepository.findByJid(uid);
		return agents == null || agents.isEmpty() ? null : agents.get(0);
	}
}
