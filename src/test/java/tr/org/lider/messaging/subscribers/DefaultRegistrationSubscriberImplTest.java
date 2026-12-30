package tr.org.lider.messaging.subscribers;

import org.mockito.InjectMocks;

class DefaultRegistrationSubscriberImplTest extends AgentRegistrationPasswordTestBase {

	@InjectMocks
	private DefaultRegistrationSubscriberImpl subscriber;

	@Override
	IRegistrationSubscriber subscriber() {
		return subscriber;
	}
}
