package tr.org.lider.messaging.subscribers;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.messaging.enums.AgentMessageType;
import tr.org.lider.messaging.messages.UserSessionMessageImpl;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.repositories.UserSessionRepository;
import tr.org.lider.services.AdService;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.TrustedCaService;
import tr.org.lider.ldap.LDAPServiceImpl;

/** What a user session message of an agent starts besides the session record. */
@ExtendWith(MockitoExtension.class)
class UserSessionSubscriberImplTest {

	private static final String FROM = "ahenk-1@im.liderahenk.org/ahenk";

	@Mock
	private AgentRepository agentRepository;
	@Mock
	private UserSessionRepository userSessionRepository;
	@Mock
	private ConfigurationService configurationService;
	@Mock
	private LDAPServiceImpl ldapService;
	@Mock
	private AdService adService;
	@Mock
	private TrustedCaService trustedCaService;

	@InjectMocks
	private UserSessionSubscriberImpl subscriber;

	private static UserSessionMessageImpl message(AgentMessageType type) {
		UserSessionMessageImpl message = new UserSessionMessageImpl();
		message.setType(type);
		message.setFrom(FROM);
		message.setAgentVersion("2.1.0");
		message.setHostname("ahenk-1");
		message.setTimestamp(new Date());
		return message;
	}

	private void registered() {
		AgentImpl agent = new AgentImpl();
		lenient().when(agentRepository.findByJid(anyString())).thenReturn(List.of(agent));
		lenient().when(agentRepository.save(any(AgentImpl.class))).thenReturn(agent);
	}

	@Test
	void login_offersTheCaWithTheVersionItReports() throws Exception {
		registered();

		subscriber.messageReceived(message(AgentMessageType.LOGIN));

		verify(trustedCaService).offer(FROM, "2.1.0");
	}

	@Test
	void logout_offersNothing() throws Exception {
		registered();

		subscriber.messageReceived(message(AgentMessageType.LOGOUT));

		verify(trustedCaService, never()).offer(anyString(), anyString());
	}

	@Test
	void agentLiderDoesNotKnow_isOfferedNothing() throws Exception {
		when(agentRepository.findByJid(anyString())).thenReturn(List.of());

		subscriber.messageReceived(message(AgentMessageType.LOGIN));

		verify(trustedCaService, never()).offer(anyString(), anyString());
	}
}
