package tr.org.lider.ldap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.apache.directory.api.ldap.model.cursor.EntryCursor;
import org.apache.directory.api.ldap.model.entry.DefaultEntry;
import org.apache.directory.api.ldap.model.entry.Entry;
import org.apache.directory.api.ldap.model.entry.Modification;
import org.apache.directory.api.ldap.model.exception.LdapException;
import org.apache.directory.api.ldap.model.exception.LdapNoPermissionException;
import org.apache.directory.api.ldap.model.message.ModifyRequest;
import org.apache.directory.api.ldap.model.message.ModifyResponseImpl;
import org.apache.directory.api.ldap.model.message.ResultCodeEnum;
import org.apache.directory.api.ldap.model.message.SearchScope;
import org.apache.directory.api.ldap.model.name.Dn;
import org.apache.directory.ldap.client.api.LdapConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.entities.CommandImpl;
import tr.org.lider.services.CommandService;
import tr.org.lider.services.ConfigurationService;

/** A move or delete the LDAP server refuses must leave access rules and group memberships as they were */
class LDAPServiceImplMoveDeleteTest {

	private static final String ROOT = "dc=liderahenk,dc=org";
	private static final String AGENTS = "ou=Agents," + ROOT;
	private static final String USERS = "ou=Users," + ROOT;
	private static final String GROUPS = "ou=User,ou=Groups," + ROOT;
	private static final String LAB = "ou=Lab," + AGENTS;
	private static final String ANKARA = "ou=Ankara," + AGENTS;
	private static final String RULE = "{0}to dn.subtree=\"" + LAB + "\" by group.exact=\"cn=lab," + GROUPS + "\" write by * break";

	private LDAPServiceImpl service;
	private final LdapConnection operator = mock(LdapConnection.class);
	private final LdapConnection admin = mock(LdapConnection.class);
	private final LdapConnection config = mock(LdapConnection.class);
	private final CommandService commandService = mock(CommandService.class);

	@BeforeEach
	void setUp() throws Exception {
		ConfigurationService configuration = mock(ConfigurationService.class);
		when(configuration.getUserGroupLdapBaseDn()).thenReturn(GROUPS);
		when(configuration.getLdapRootDn()).thenReturn(ROOT);
		service = spy(new LDAPServiceImpl());
		ReflectionTestUtils.setField(service, "configurationService", configuration);
		ReflectionTestUtils.setField(service, "commandService", commandService);
		doReturn(operator).when(service).getConnection();
		doReturn(admin).when(service).getConnectionForAdmin();
		doReturn(config).when(service).openConfigConnection();
		doNothing().when(service).releaseConnection(any());
		doReturn(List.of()).when(service).findSubEntries(anyString(), anyString(), any(String[].class), any());
		entry(LAB, DNType.ORGANIZATIONAL_UNIT);
		entry(ANKARA, DNType.ORGANIZATIONAL_UNIT);

		Entry database = new DefaultEntry("olcDatabase={1}mdb,cn=config");
		database.add("olcAccess", RULE);
		when(config.lookup(anyString(), any(String[].class))).thenReturn(database);
		configAnswers(ResultCodeEnum.SUCCESS);
	}

	private LdapEntry entry(String dn, DNType type) throws Exception {
		LdapEntry entry = mock(LdapEntry.class);
		when(entry.getDistinguishedName()).thenReturn(dn);
		when(entry.getType()).thenReturn(type);
		when(entry.getHasSubordinates()).thenReturn("FALSE");
		doReturn(List.of(entry)).when(service).findSubEntries(eq(dn), anyString(), any(String[].class), eq(SearchScope.OBJECT));
		return entry;
	}

	private void configAnswers(ResultCodeEnum code) throws Exception {
		ModifyResponseImpl response = new ModifyResponseImpl();
		response.getLdapResult().setResultCode(code);
		when(config.modify(any(ModifyRequest.class))).thenReturn(response);
	}

	private void assertNothingFollowed() throws Exception {
		verify(service, never()).openConfigConnection();
		verify(service, never()).getConnectionForAdmin();
	}

	@Test
	void refusedMove_changesNoRuleAndNoMembership() throws Exception {
		doThrow(new LdapNoPermissionException("no write access to parent")).when(operator).move(LAB, ANKARA);

		assertThrows(LdapException.class, () -> service.moveEntry(LAB, ANKARA, AGENTS));

		assertNothingFollowed();
	}

	@Test
	void acceptedMove_thenChangesTheRulesInOneRequest() throws Exception {
		assertEquals("ou=Lab," + ANKARA, service.moveEntry(LAB, ANKARA, AGENTS));

		ArgumentCaptor<ModifyRequest> sent = ArgumentCaptor.forClass(ModifyRequest.class);
		InOrder order = inOrder(operator, config);
		order.verify(operator).move(LAB, ANKARA);
		order.verify(config).modify(sent.capture());
		List<Modification> modifications = List.copyOf(sent.getValue().getModifications());
		assertEquals(RULE, modifications.get(0).getAttribute().getString());
		assertTrue(modifications.stream().skip(1).anyMatch(m -> m.getAttribute().get().getString()
				.contains("to dn.subtree=\"ou=Lab," + ANKARA + "\"")));
		verify(config).close();
	}

	@Test
	void rulesTheServerRefuses_areReported() throws Exception {
		configAnswers(ResultCodeEnum.OTHER);

		assertThrows(LdapException.class, () -> service.moveEntry(LAB, ANKARA, AGENTS));
	}

	@Test
	void movedUser_isRenamedInItsGroups() throws Exception {
		String user = "uid=ali," + USERS;
		String folder = "ou=Staff," + USERS;
		Dn group = new Dn("cn=team," + GROUPS);
		entry(user, DNType.USER);
		entry(folder, DNType.ORGANIZATIONAL_UNIT);
		EntryCursor cursor = mock(EntryCursor.class);
		when(cursor.next()).thenReturn(true, false);
		when(cursor.get()).thenReturn(new DefaultEntry(group));
		when(admin.search(eq(ROOT), eq("(member=" + user + ")"), eq(SearchScope.SUBTREE), any(String[].class))).thenReturn(cursor);

		service.moveEntry(user, folder, USERS);

		InOrder order = inOrder(operator, admin);
		order.verify(operator).move(user, folder);
		order.verify(admin).modify(eq(group), any(Modification.class), any(Modification.class));
		verify(service, never()).openConfigConnection();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			// all user groups, sent to the screen of clients
			GROUPS + "|" + ANKARA + "|" + AGENTS,
			// a client folder over the user folder with the same name
			LAB + "|" + USERS + "|" + AGENTS,
			AGENTS + "|" + ANKARA + "|" + AGENTS,
			"OU=agents," + ROOT + "|" + ANKARA + "|" + AGENTS,
			"CN=AdminGroups," + GROUPS + "|" + "ou=Ops," + GROUPS + "|" + GROUPS,
			LAB + "|" + LAB + "|" + AGENTS,
			"ou=Missing," + AGENTS + "|" + ANKARA + "|" + AGENTS })
	void moveThatIsNotAllowed_neverReachesTheServer(String source, String destination, String tree) throws Exception {
		assertThrows(LdapException.class, () -> service.moveEntry(source, destination, tree));

		verify(operator, never()).move(anyString(), anyString());
		assertNothingFollowed();
	}

	@Test
	void refusedDelete_changesNoRule() throws Exception {
		doThrow(new LdapNoPermissionException("no write access to parent")).when(operator).delete(any(Dn.class));

		assertThrows(LdapException.class, () -> service.deleteTree(LAB, AGENTS));

		verify(operator).delete(any(Dn.class));
		assertNothingFollowed();
	}

	@Test
	void acceptedDelete_thenRemovesTheRules() throws Exception {
		service.deleteTree(LAB, AGENTS);

		InOrder order = inOrder(operator, config);
		order.verify(operator).delete(any(Dn.class));
		order.verify(config).modify(any(ModifyRequest.class));
	}

	@Test
	void refusedDeleteOfTheEmptiedFolder_isReported() throws Exception {
		LdapEntry lab = entry(LAB, DNType.ORGANIZATIONAL_UNIT);
		when(lab.getHasSubordinates()).thenReturn("TRUE");
		when(lab.getChildEntries()).thenReturn(List.of());
		doThrow(new LdapNoPermissionException("no write access to parent")).when(operator).delete(any(Dn.class));

		assertThrows(LdapException.class, () -> service.deleteTree(LAB, AGENTS));

		assertNothingFollowed();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			GROUPS + "|" + "ou=Agent,ou=Groups," + ROOT,
			GROUPS + "|" + GROUPS,
			"CN=AdminGroups," + GROUPS + "|" + GROUPS })
	void deleteThatIsNotAllowed_neverReachesTheServer(String dn, String tree) throws Exception {
		assertThrows(LdapException.class, () -> service.deleteTree(dn, tree));

		verify(operator, never()).delete(any(Dn.class));
		assertNothingFollowed();
	}

	private static final String ALI = "uid=ali," + USERS;

	private static Entry group(String cn, String... members) throws Exception {
		Entry group = new DefaultEntry("cn=" + cn + "," + GROUPS);
		group.add("member", members);
		return group;
	}

	/** ali is in these groups, a policy is assigned to each of them */
	private CommandImpl groupsOfAli(Entry... groups) throws Exception {
		LdapEntry user = entry(ALI, DNType.USER);
		doReturn(user).when(service).getEntryDetail(ALI);
		EntryCursor cursor = mock(EntryCursor.class);
		Iterator<Entry> entries = List.of(groups).iterator();
		when(cursor.next()).thenAnswer(call -> entries.hasNext());
		when(cursor.get()).thenAnswer(call -> entries.next());
		when(admin.search(eq(ROOT), eq("(member=" + ALI + ")"), eq(SearchScope.SUBTREE), any(String[].class))).thenReturn(cursor);
		CommandImpl policy = new CommandImpl();
		when(commandService.findAllByDN(anyString())).thenReturn(List.of(policy));
		return policy;
	}

	@Test
	void refusedDeleteOfAUser_keepsGroupsAndPolicies() throws Exception {
		CommandImpl policy = groupsOfAli(group("team", ALI));
		List<LdapEntry> found = List.of(mock(LdapEntry.class));
		when(found.get(0).getDistinguishedName()).thenReturn("cn=team," + GROUPS);
		when(found.get(0).getAttributesMultiValues()).thenReturn(Map.of("member", new String[] { ALI }));
		doReturn(found).when(service).search(eq("member"), eq(ALI), any(String[].class));
		doReturn(entry("cn=team," + GROUPS, DNType.GROUP)).when(service).getOuAndOuSubTreeDetail(anyString());
		doThrow(new LdapNoPermissionException("no write access to parent")).when(operator).delete(any(Dn.class));

		assertThrows(LdapException.class, () -> service.deleteEntry(ALI));

		assertFalse(policy.isDeleted());
		verify(commandService, never()).updateCommand(any());
		assertNothingFollowed();
	}

	@Test
	void deletedUser_leavesItsGroups() throws Exception {
		CommandImpl policy = groupsOfAli(group("team", ALI, "uid=veli," + USERS));

		service.deleteEntry(ALI);

		InOrder order = inOrder(operator, admin);
		order.verify(operator).delete(new Dn(ALI));
		order.verify(admin).modify(eq(new Dn("cn=team," + GROUPS)), any(Modification.class));
		verify(admin, never()).delete(any(Dn.class));
		assertFalse(policy.isDeleted());
	}

	@Test
	void groupWithoutAnotherMember_isDeletedWithItsPolicies() throws Exception {
		CommandImpl policy = groupsOfAli(group("team", ALI));

		service.deleteEntry(ALI);

		verify(admin).delete(new Dn("cn=team," + GROUPS));
		assertTrue(policy.isDeleted());
	}

	@Test
	void adminGroup_staysWhenItsLastMemberIsDeleted() throws Exception {
		CommandImpl policy = groupsOfAli(group("adminGroups", ALI));

		service.deleteEntry(ALI);

		verify(admin, never()).delete(any(Dn.class));
		assertFalse(policy.isDeleted());
	}

	@Test
	void groupThatFails_keepsItsPolicies_andTheOthersGoOn() throws Exception {
		CommandImpl policy = groupsOfAli(group("team", ALI), group("staff", ALI, "uid=veli," + USERS));
		doThrow(new LdapException("busy")).when(admin).delete(any(Dn.class));

		service.deleteEntry(ALI);

		assertFalse(policy.isDeleted());
		verify(admin).modify(eq(new Dn("cn=staff," + GROUPS)), any(Modification.class));
	}
}
