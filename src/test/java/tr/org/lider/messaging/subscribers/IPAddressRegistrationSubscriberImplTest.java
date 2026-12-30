package tr.org.lider.messaging.subscribers;

import org.mockito.InjectMocks;

class IPAddressRegistrationSubscriberImplTest extends AgentRegistrationPasswordTestBase {

	@InjectMocks
	private IPAddressRegistrationSubscriberImpl subscriber;

	@Override
	IRegistrationSubscriber subscriber() {
		return subscriber;
	}
}
