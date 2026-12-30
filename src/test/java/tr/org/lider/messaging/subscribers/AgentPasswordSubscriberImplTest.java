package tr.org.lider.messaging.subscribers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static tr.org.lider.messaging.subscribers.SshaAssertions.isSshaOf;

import java.util.List;
import java.util.UUID;

import org.apache.directory.api.ldap.model.exception.LdapException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import tr.org.lider.entities.AgentImpl;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.messaging.enums.LiderMessageType;
import tr.org.lider.messaging.messages.AgentPasswordMessageImpl;
import tr.org.lider.messaging.messages.AgentPasswordResponseMessageImpl;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.services.ConfigurationService;

/**
 * An agent whose password was made from its MAC address sends a new one over its own XMPP session
 * (ZA-26122214001). Only the entry of the sender changes, and only to a strong password.
 */
@ExtendWith(MockitoExtension.class)
class AgentPasswordSubscriberImplTest {

	private static final String DN = "cn=pardus,ou=Agents,dc=liderahenk,dc=org";
	private static final String FROM = "pardus@im.liderahenk.org/ahenk";
	private static final String NEW_PASSWORD = UUID.randomUUID().toString();

	@Mock
	private LDAPServiceImpl ldapService;
	@Mock
	private ConfigurationService configurationService;
	@Mock
	private AgentRepository agentRepository;

	@InjectMocks
	private AgentPasswordSubscriberImpl subscriber;

	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	private final Logger subscriberLogger = (Logger) LoggerFactory.getLogger(AgentPasswordSubscriberImpl.class);
	private Level subscriberLevel;

	@BeforeEach
	void setUp() {
		lenient().when(configurationService.getXmppServiceName()).thenReturn("im.liderahenk.org");
		logs.start();
		subscriberLevel = subscriberLogger.getLevel();
		subscriberLogger.setLevel(Level.TRACE);
		((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
	}

	@AfterEach
	void tearDown() {
		((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
		subscriberLogger.setLevel(subscriberLevel);
	}

	private void registered() {
		AgentImpl agent = new AgentImpl();
		agent.setId(7L);
		agent.setJid("pardus");
		agent.setDn(DN);
		agent.setPassword(UUID.nameUUIDFromBytes("'08:00:27:aa:bb:cc'".getBytes()).toString());
		when(agentRepository.findByJid("pardus")).thenReturn(List.of(agent));
	}

	private static AgentPasswordMessageImpl request(String from, String password) {
		AgentPasswordMessageImpl message = new AgentPasswordMessageImpl();
		message.setFrom(from);
		message.setPassword(password);
		message.setRequestId("istek-1");
		return message;
	}

	@Test
	void unknownSender_isIgnored() throws Exception {
		when(agentRepository.findByJid("8472613")).thenReturn(List.of());

		assertNull(subscriber.messageReceived(request("8472613@im.liderahenk.org/x", NEW_PASSWORD)));

		verifyNoInteractions(ldapService);
		verify(agentRepository, never()).updatePassword(anyLong(), any());
	}

	@ParameterizedTest
	@ValueSource(strings = { "pardus@baska.alan/ahenk", "pardus", "@im.liderahenk.org/x", "pardus@" })
	void senderOfAnotherServiceOrMalformed_isIgnored(String from) throws Exception {
		assertNull(subscriber.messageReceived(request(from, NEW_PASSWORD)));

		verifyNoInteractions(ldapService, agentRepository);
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {
			// the password of ahenk 2.0.4: made from the MAC address
			"a7f3c1e2-5b4d-3c8a-9e1f-2d6b8a4c0e57",
			// time and MAC address
			"6ba7b810-9dad-11d1-80b4-00c04fd430c8",
			"kisaparola",
			"0123456789abcdef0123456789abcde",
			"a7f3c1e2 5b4d 4c8a 9e1f 2d6b8a4c0e57",
			"a7f3c1e2-5b4d-4c8a-9e1f-2d6b8a4c0e5%",
			"a7f3c1e2-5b4d-4c8a-9e1f-2d6b8a4c0e57\nldap_uri = ldap://baska" })
	void weakOrShortPassword_isRejected(String password) throws Exception {
		registered();

		AgentPasswordResponseMessageImpl response = subscriber.messageReceived(request(FROM, password));

		assertEquals(AgentPasswordResponseMessageImpl.STATUS_ERROR, response.getStatus());
		verifyNoInteractions(ldapService);
		verify(agentRepository, never()).updatePassword(anyLong(), any());
	}

	@Test
	void success_updatesOnlySendersEntry() throws Exception {
		registered();

		AgentPasswordResponseMessageImpl response = subscriber.messageReceived(request(FROM, NEW_PASSWORD));

		verify(ldapService).replaceAttributeAsAdmin(eq(DN), eq("userPassword"),
				argThat((String value) -> isSshaOf(value, NEW_PASSWORD)));
		verifyNoMoreInteractions(ldapService);
		verify(agentRepository).updatePassword(7L, "");
		assertEquals(AgentPasswordResponseMessageImpl.STATUS_SUCCESS, response.getStatus());
		assertEquals(LiderMessageType.CHANGE_AGENT_PASSWORD_RESPONSE, response.getType());
		assertEquals("istek-1", response.getRequestId());
		assertEquals(FROM, response.getRecipient());
	}

	@Test
	void longRandomPasswordOfAnotherForm_isAccepted() throws Exception {
		registered();
		String password = "Zk3_q8-Vb1xYw0Tn5Rm2Lp7Hc4Jd6Fg9Se1Ua3Wo5Ki";

		AgentPasswordResponseMessageImpl response = subscriber.messageReceived(request(FROM, password));

		verify(ldapService).replaceAttributeAsAdmin(eq(DN), eq("userPassword"),
				argThat((String value) -> isSshaOf(value, password)));
		assertEquals(AgentPasswordResponseMessageImpl.STATUS_SUCCESS, response.getStatus());
	}

	@Test
	void ldapFailure_returnsError() throws Exception {
		registered();
		doThrow(new LdapException("NO_SUCH_OBJECT")).when(ldapService).replaceAttributeAsAdmin(anyString(), anyString(), anyString());

		AgentPasswordResponseMessageImpl response = subscriber.messageReceived(request(FROM, NEW_PASSWORD));

		assertEquals(AgentPasswordResponseMessageImpl.STATUS_ERROR, response.getStatus());
		assertEquals("istek-1", response.getRequestId());
		verify(agentRepository, never()).updatePassword(anyLong(), any());
	}

	@Test
	void recordFailureAfterLdap_stillSucceeds() throws Exception {
		// LDAP is what ejabberd and sssd check: the agent must take the password LDAP now has
		registered();
		when(agentRepository.updatePassword(7L, "")).thenThrow(new IllegalStateException("db"));

		AgentPasswordResponseMessageImpl response = subscriber.messageReceived(request(FROM, NEW_PASSWORD));

		assertEquals(AgentPasswordResponseMessageImpl.STATUS_SUCCESS, response.getStatus());
	}

	@Test
	void passwordIsNeverLogged() throws Exception {
		registered();
		subscriber.messageReceived(request(FROM, NEW_PASSWORD));
		doThrow(new LdapException("modify of " + DN + " with " + NEW_PASSWORD + " refused"))
				.when(ldapService).replaceAttributeAsAdmin(anyString(), anyString(), anyString());
		subscriber.messageReceived(request(FROM, NEW_PASSWORD));
		String weak = "a7f3c1e2-5b4d-3c8a-9e1f-2d6b8a4c0e57";
		subscriber.messageReceived(request(FROM, weak));

		assertFalse(logs.list.isEmpty());
		for (ILoggingEvent event : logs.list) {
			String text = event.getFormattedMessage()
					+ (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()));
			assertFalse(text.contains(NEW_PASSWORD), text);
			assertFalse(text.contains(weak), text);
		}
	}

	@Test
	void messageToString_hidesPassword() {
		assertFalse(request(FROM, NEW_PASSWORD).toString().contains(NEW_PASSWORD));
	}

	@Test
	void startup_logsAgentsStillUsingMacDerivedPasswords() {
		when(agentRepository.countMacDerivedPasswords()).thenReturn(3L);

		subscriber.logAgentsWithMacDerivedPasswords();

		assertTrue(logs.list.stream().anyMatch(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().contains("3")));
	}

	@Test
	void startup_withoutMacDerivedPasswords_logsNothing() {
		when(agentRepository.countMacDerivedPasswords()).thenReturn(0L);

		subscriber.logAgentsWithMacDerivedPasswords();

		assertTrue(logs.list.stream().noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN)));
	}

	@Test
	void startup_countFailure_doesNotStopLider() {
		when(agentRepository.countMacDerivedPasswords()).thenThrow(new IllegalStateException("db"));

		subscriber.logAgentsWithMacDerivedPasswords();
	}
}
