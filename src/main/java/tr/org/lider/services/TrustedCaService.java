package tr.org.lider.services;

import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import tr.org.lider.message.service.XMPPMessagingService;
import tr.org.lider.message.service.XmppTlsSettings;
import tr.org.lider.messaging.messages.TrustedCaMessageImpl;
import tr.org.lider.repositories.AgentRepository;

/**
 * Gives agents the CA Lider verifies the XMPP server with (TRUSTED_CA). Only while Lider itself is logged in over
 * TLS verified with lider.xmpp.ca-file, only to agents of ahenk 2.1.0 and later, once in each session of an agent:
 * when it comes online (version known to Lider) or when it reports its version with a user login.
 */
@Service
public class TrustedCaService {

	/** first ahenk version that takes the CA */
	static final List<Integer> SINCE = List.of(2, 1, 0);

	private static final Logger logger = LoggerFactory.getLogger(TrustedCaService.class);

	private final XmppTlsSettings settings;
	private final ObjectProvider<XMPPMessagingService> messaging;
	private final AgentRepository agentRepository;
	/** bare JIDs that got the CA in their current session */
	private final Set<String> delivered = ConcurrentHashMap.newKeySet();

	public TrustedCaService(XmppTlsSettings settings, ObjectProvider<XMPPMessagingService> messaging,
			AgentRepository agentRepository) {
		this.settings = settings;
		this.messaging = messaging;
		this.agentRepository = agentRepository;
	}

	/** jid came online: a new session; its version is the one Lider has for it */
	public void onAgentOnline(String jid) {
		String bare = bare(jid);
		delivered.remove(bare);
		if (settings.caCertificates().isEmpty()) {
			return;
		}
		offer(jid, AgentVersions.of(agentRepository, bare.split("@", 2)[0]));
	}

	public void onAgentOffline(String jid) {
		delivered.remove(bare(jid));
	}

	/**
	 * Sends the CA to jid when the conditions hold and it has not got it in this session; true when sent.
	 */
	public boolean offer(String jid, String agentVersion) {
		Optional<String> certificates = settings.caCertificates();
		if (jid == null || certificates.isEmpty() || !AgentVersions.isAtLeast(agentVersion, SINCE)) {
			return false;
		}
		XMPPMessagingService service = messaging.getIfAvailable();
		if (service == null || !service.isSecureConnection()) {
			return false;
		}
		String bare = bare(jid);
		TrustedCaMessageImpl message = new TrustedCaMessageImpl(bare, certificates.get(), new Date());
		if (!delivered.add(bare)) {
			return false;
		}
		try {
			service.sendMessage(message);
			logger.info("CA of the XMPP server is sent to {}", bare);
			return true;
		} catch (Exception e) {
			delivered.remove(bare);
			logger.warn("CA of the XMPP server cannot be sent to {}: {}", bare, e.getMessage());
			return false;
		}
	}

	private static String bare(String jid) {
		String text = jid == null ? "" : jid.trim();
		int slash = text.indexOf('/');
		return (slash < 0 ? text : text.substring(0, slash)).toLowerCase(Locale.ROOT);
	}
}
