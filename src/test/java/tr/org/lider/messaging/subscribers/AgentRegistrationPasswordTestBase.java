package tr.org.lider.messaging.subscribers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static tr.org.lider.messaging.subscribers.SshaAssertions.isSshaOf;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.ldap.DNType;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.ldap.LdapSearchFilterAttribute;
import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.messaging.enums.AgentMessageType;
import tr.org.lider.messaging.enums.StatusCode;
import tr.org.lider.messaging.messages.IRegistrationResponseMessage;
import tr.org.lider.messaging.messages.RegistrationMessageImpl;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.security.CustomPasswordEncoder;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.RegistrationTemplateService;

/**
 * Agents register with a random password (ZA-26122214001), not the one made from the MAC address again:
 * whenever Lider takes the registration of an agent entry, the entry must take the new password.
 * Each registration subscriber runs these tests.
 */
@ExtendWith(MockitoExtension.class)
abstract class AgentRegistrationPasswordTestBase {

	static final String DN = "cn=pardus,ou=Agents,dc=liderahenk,dc=org";
	static final String MAC = "'08:00:27:aa:bb:cc'";
	static final String OLD_PASSWORD = UUID.nameUUIDFromBytes(MAC.getBytes()).toString();
	static final String NEW_PASSWORD = UUID.randomUUID().toString();

	@Mock
	IMessagingService messagingService;
	@Mock
	LDAPServiceImpl ldapService;
	@Mock
	ConfigurationService configurationService;
	@Mock
	AgentRepository agentDao;
	@Mock
	CustomPasswordEncoder passwordEncoder;
	@Mock
	RegistrationTemplateService registrationTemplateService;

	abstract IRegistrationSubscriber subscriber();

	static RegistrationMessageImpl registration(String macAddresses) {
		RegistrationMessageImpl message = new RegistrationMessageImpl();
		message.setType(AgentMessageType.REGISTER);
		message.setFrom("pardus@im.liderahenk.org/ahenk");
		message.setPassword(NEW_PASSWORD);
		message.setHostname("pardus");
		message.setIpAddresses("'192.168.56.137'");
		message.setMacAddresses(macAddresses);
		message.setData(new HashMap<>());
		message.setUserName("lider-admin");
		message.setUserPassword("admin-password");
		message.setTimestamp(new Date());
		return message;
	}

	static LdapEntry entry(DNType type) {
		LdapEntry entry = new LdapEntry();
		entry.setDistinguishedName(DN);
		entry.setType(type);
		return entry;
	}

	@BeforeEach
	void administrator() throws Exception {
		LdapEntry administrator = new LdapEntry();
		administrator.setDistinguishedName("uid=lider-admin,ou=users,dc=liderahenk,dc=org");
		administrator.setUserPassword("{SSHA}admin");
		when(ldapService.findSubEntries(anyString(), any(), any())).thenReturn(List.of(administrator));
		when(passwordEncoder.matches("admin-password", "{SSHA}admin")).thenReturn(true);
		when(ldapService.search(any(), anyList(), any())).thenReturn(List.of(new LdapEntry()));
		when(configurationService.getAgentLdapJidAttribute()).thenReturn("uid");
		when(configurationService.getAgentLdapObjectClasses()).thenReturn("pardusDevice,device");
		lenient().when(configurationService.getXmppServiceName()).thenReturn("im.liderahenk.org");
	}

	/** The search for agents finds the entry only if it is one, the search by name alone finds any entry. */
	void ldapHas(LdapEntry entry) throws Exception {
		if (entry.getType() == DNType.AHENK) {
			when(ldapService.search(argThat(AgentRegistrationPasswordTestBase::looksForTheAgent), any()))
					.thenReturn(List.of(entry));
		}
		lenient().when(ldapService.search(eq("uid"), eq("pardus"), any())).thenReturn(List.of(entry));
	}

	static boolean looksForTheAgent(List<LdapSearchFilterAttribute> filter) {
		return filter != null && filterOf(filter)
				.equals(List.of("uid=pardus", "objectClass=pardusDevice", "objectClass=device"));
	}

	static List<String> filterOf(List<LdapSearchFilterAttribute> filter) {
		return filter.stream()
				.map(part -> part.getAttributeName() + part.getOperator().getOperator() + part.getAttributeValue())
				.collect(Collectors.toList());
	}

	static AgentImpl agentRecord(String macAddresses) {
		AgentImpl agent = new AgentImpl();
		agent.setJid("pardus");
		agent.setDn(DN);
		agent.setPassword(OLD_PASSWORD);
		agent.setMacAddresses(macAddresses);
		return agent;
	}

	void recordWith(String macAddresses) {
		when(agentDao.findByJid("pardus")).thenReturn(List.of(agentRecord(macAddresses)));
	}

	@Test
	void sameMachine_newRandomPassword_updatesLdapAndAgentRecord() throws Exception {
		ldapHas(entry(DNType.AHENK));
		recordWith(MAC);

		IRegistrationResponseMessage reply = (IRegistrationResponseMessage) subscriber().messageReceived(registration(MAC));

		verify(ldapService).updateEntry(eq(DN), eq("userPassword"), argThat((String value) -> isSshaOf(value, NEW_PASSWORD)));
		ArgumentCaptor<AgentImpl> saved = ArgumentCaptor.forClass(AgentImpl.class);
		verify(agentDao).save(saved.capture());
		assertEquals("", saved.getValue().getPassword());
		assertEquals(DN, saved.getValue().getDn());
		// the agent carries on as registered, with the DN it had
		assertEquals(StatusCode.REGISTERED, reply.getStatus());
		assertEquals(DN, reply.getAgentDn());
	}

	@Test
	void otherMachineWithTheSameName_doesNotTakeThePassword() throws Exception {
		ldapHas(entry(DNType.AHENK));
		recordWith(MAC);

		IRegistrationResponseMessage reply = (IRegistrationResponseMessage) subscriber()
				.messageReceived(registration("'08:00:27:11:22:33'"));

		verify(ldapService, never()).updateEntry(anyString(), eq("userPassword"), anyString());
		verify(agentDao, never()).save(any());
		assertEquals(StatusCode.ALREADY_EXISTS, reply.getStatus());
	}

	@Test
	void agentEntryLeftWithoutRecord_takesTheNewPassword() throws Exception {
		// deleted on Lider while its LDAP entry stayed, for example when deleting the entry failed
		ldapHas(entry(DNType.AHENK));
		when(agentDao.findByJid("pardus")).thenReturn(List.of());

		IRegistrationResponseMessage reply = (IRegistrationResponseMessage) subscriber().messageReceived(registration(MAC));

		verify(ldapService).updateEntry(eq(DN), eq("userPassword"), argThat((String value) -> isSshaOf(value, NEW_PASSWORD)));
		ArgumentCaptor<AgentImpl> saved = ArgumentCaptor.forClass(AgentImpl.class);
		verify(agentDao).save(saved.capture());
		assertEquals(DN, saved.getValue().getDn());
		assertEquals("", saved.getValue().getPassword());
		assertEquals(StatusCode.REGISTERED, reply.getStatus());
	}

	@SuppressWarnings("unchecked")
	@Test
	void registration_storesHashedPassword() throws Exception {
		// a machine Lider has not seen: no LDAP entry, no record
		when(configurationService.getAgentLdapIdAttribute()).thenReturn("cn");
		when(configurationService.getAgentLdapBaseDn()).thenReturn("ou=Agents,dc=liderahenk,dc=org");

		IRegistrationResponseMessage reply = (IRegistrationResponseMessage) subscriber().messageReceived(registration(MAC));

		ArgumentCaptor<Map<String, String[]>> attributes = ArgumentCaptor.forClass(Map.class);
		verify(ldapService).addEntry(eq(DN), attributes.capture());
		String[] userPassword = attributes.getValue().get("userPassword");
		assertEquals(1, userPassword.length);
		assertTrue(isSshaOf(userPassword[0], NEW_PASSWORD));
		ArgumentCaptor<AgentImpl> saved = ArgumentCaptor.forClass(AgentImpl.class);
		verify(agentDao).save(saved.capture());
		assertEquals("", saved.getValue().getPassword());
		assertEquals(StatusCode.REGISTERED, reply.getStatus());
	}

	@Test
	void oldAgentRegistering_recordKeepsThePasswordMadeFromItsMac() throws Exception {
		// ahenk 2.0.4 and older: Lider counts these at startup until they change it
		ldapHas(entry(DNType.AHENK));
		recordWith(MAC);
		RegistrationMessageImpl message = registration(MAC);
		message.setPassword(OLD_PASSWORD);

		subscriber().messageReceived(message);

		verify(ldapService).updateEntry(eq(DN), eq("userPassword"), argThat((String value) -> isSshaOf(value, OLD_PASSWORD)));
		ArgumentCaptor<AgentImpl> saved = ArgumentCaptor.forClass(AgentImpl.class);
		verify(agentDao).save(saved.capture());
		assertEquals(OLD_PASSWORD, saved.getValue().getPassword());
	}

	@Test
	void userEntryWithTheSameName_isRejectedEveryTime() throws Exception {
		ldapHas(entry(DNType.USER));

		// the first message used to leave a record with the DN of the user, the second one changed the password
		for (int i = 0; i < 2; i++) {
			IRegistrationResponseMessage reply = (IRegistrationResponseMessage) subscriber()
					.messageReceived(registration(MAC));
			assertEquals(StatusCode.NOT_AUTHORIZED, reply.getStatus());
		}

		verifyNothingWritten();
	}

	@Test
	void recordWithTheDnOfAUser_doesNotChangeThePasswordOfTheUser() throws Exception {
		// left by a registration before the search was limited to agents
		ldapHas(entry(DNType.USER));
		lenient().when(agentDao.findByJid("pardus")).thenReturn(List.of(agentRecord(MAC)));

		IRegistrationResponseMessage reply = (IRegistrationResponseMessage) subscriber().messageReceived(registration(MAC));

		assertEquals(StatusCode.NOT_AUTHORIZED, reply.getStatus());
		verifyNothingWritten();
	}

	@Test
	void unregister_deletesTheAgentEntry() throws Exception {
		ldapHas(entry(DNType.AHENK));
		RegistrationMessageImpl message = registration(MAC);
		message.setType(AgentMessageType.UNREGISTER);

		IRegistrationResponseMessage reply = (IRegistrationResponseMessage) subscriber().messageReceived(message);

		verify(ldapService).deleteEntry(DN);
		assertEquals(StatusCode.UNREGISTERED, reply.getStatus());
	}

	@Test
	void unregisterWithTheNameOfAUser_doesNotDeleteTheUser() throws Exception {
		ldapHas(entry(DNType.USER));
		RegistrationMessageImpl message = registration(MAC);
		message.setType(AgentMessageType.UNREGISTER);

		subscriber().messageReceived(message);

		verify(ldapService, never()).deleteEntry(any());
	}

	@SuppressWarnings("unchecked")
	@Test
	void wildcardInTheName_isEscaped() throws Exception {
		RegistrationMessageImpl message = registration(MAC);
		message.setType(AgentMessageType.UNREGISTER);
		message.setFrom("*@im.liderahenk.org");

		subscriber().messageReceived(message);

		ArgumentCaptor<List<LdapSearchFilterAttribute>> filter = ArgumentCaptor.forClass(List.class);
		verify(ldapService).search(filter.capture(), any());
		assertEquals("uid=\\2a", filterOf(filter.getValue()).get(0));
		verify(ldapService, never()).deleteEntry(any());
	}

	void verifyNothingWritten() throws Exception {
		verify(ldapService, never()).updateEntry(any(), any(), any());
		verify(ldapService, never()).addEntry(any(), any());
		verify(agentDao, never()).save(any());
	}
}
