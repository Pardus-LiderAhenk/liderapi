package tr.org.lider.messaging.subscribers;

import org.springframework.stereotype.Component;

import tr.org.lider.services.TrustedCaService;

@Component
public class PresenceSubscriberImpl  implements IPresenceSubscriber{

	private final TrustedCaService trustedCaService;

	public PresenceSubscriberImpl(TrustedCaService trustedCaService) {
		this.trustedCaService = trustedCaService;
	}

	@Override
	public void onAgentOnline(String jid) {
		// ahenk 2.1.0 and later get the CA Lider verifies the XMPP server with
		trustedCaService.onAgentOnline(jid);
	}

	@Override
	public void onAgentOffline(String jid) {
		trustedCaService.onAgentOffline(jid);
	}
	
	@Override
	public void onAgentActive(String jid) {
		
	}
	
	@Override
	public void onAgentPassive(String jid) {
		
	}

}
