package tr.org.lider.messaging.subscribers;

import org.mockito.InjectMocks;

class HostNameRegistrationSubscriberImplTest extends AgentRegistrationPasswordTestBase {

	@InjectMocks
	private HostNameRegistrationSubscriberImpl subscriber;

	@Override
	IRegistrationSubscriber subscriber() {
		return subscriber;
	}
}
