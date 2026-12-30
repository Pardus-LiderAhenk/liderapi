package tr.org.lider.messaging.subscribers;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

import tr.org.lider.services.TrustedCaService;

class PresenceSubscriberImplTest {

	private final TrustedCaService trustedCa = mock(TrustedCaService.class);
	private final PresenceSubscriberImpl subscriber = new PresenceSubscriberImpl(trustedCa);

	@Test
	void agentComingOnline_isOfferedTheCa() {
		subscriber.onAgentOnline("ahenk-1@im.liderahenk.org/ahenk");

		verify(trustedCa).onAgentOnline("ahenk-1@im.liderahenk.org/ahenk");
	}

	@Test
	void agentGoingOffline_endsItsSession() {
		subscriber.onAgentOffline("ahenk-1@im.liderahenk.org/ahenk");

		verify(trustedCa).onAgentOffline("ahenk-1@im.liderahenk.org/ahenk");
	}
}
