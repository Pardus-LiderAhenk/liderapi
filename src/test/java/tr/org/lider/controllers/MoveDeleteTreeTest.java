package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.apache.directory.api.ldap.model.exception.LdapException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.ldap.DNType;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.OperationLogService;

/** Every screen may move and delete only in its own tree, whatever DN the request names */
class MoveDeleteTreeTest {

	private static final String SOURCE = "ou=a,dc=org";
	private static final String DESTINATION = "ou=b,dc=org";

	private final LDAPServiceImpl ldapService = mock(LDAPServiceImpl.class);
	private final ConfigurationService configurationService = mock(ConfigurationService.class);
	private final OperationLogService operationLogService = mock(OperationLogService.class);

	@BeforeEach
	void setUp() {
		when(configurationService.getAgentLdapBaseDn()).thenReturn("agents");
		when(configurationService.getUserLdapBaseDn()).thenReturn("users");
		when(configurationService.getAhenkGroupLdapBaseDn()).thenReturn("agentGroups");
		when(configurationService.getUserGroupLdapBaseDn()).thenReturn("userGroups");
		when(configurationService.getUserLdapRolesDn()).thenReturn("roles");
	}

	private <T> T wire(T controller) {
		ReflectionTestUtils.setField(controller, "ldapService", ldapService);
		ReflectionTestUtils.setField(controller, "configurationService", configurationService);
		ReflectionTestUtils.setField(controller, "operationLogService", operationLogService);
		return controller;
	}

	@Test
	void clientGroups() throws Exception {
		ComputerGroupsController controller = wire(new ComputerGroupsController());
		controller.moveEntry(SOURCE, DESTINATION);
		controller.deleteEntry(SOURCE);

		verify(ldapService).moveEntry(SOURCE, DESTINATION, "agentGroups");
		verify(ldapService).deleteTree(SOURCE, "agentGroups");
	}

	@Test
	void userGroups() throws Exception {
		UserGroupsController controller = wire(new UserGroupsController());
		controller.moveEntry(SOURCE, DESTINATION);
		controller.deleteEntry("cn=x,userGroups");

		verify(ldapService).moveEntry(SOURCE, DESTINATION, "userGroups");
		verify(ldapService).deleteTree("cn=x,userGroups", "userGroups");
	}

	@Test
	void roles() throws Exception {
		SudoGroupsController controller = wire(new SudoGroupsController());
		controller.moveEntry(SOURCE, DESTINATION);
		controller.deleteEntry(SOURCE);

		verify(ldapService).moveEntry(SOURCE, DESTINATION, "roles");
		verify(ldapService).deleteTree(SOURCE, "roles");
	}

	@Test
	void users() throws Exception {
		UserController controller = wire(new UserController());
		controller.moveEntry(SOURCE, DESTINATION, "ali");
		controller.deleteUserOu(new LdapEntry[] { folder() });

		verify(ldapService).moveEntry(SOURCE, DESTINATION, "users");
		verify(ldapService).deleteTree(SOURCE, "users");
	}

	@Test
	void clients() throws Exception {
		ComputerController controller = wire(new ComputerController());
		LdapEntry folder = folder();
		when(folder.getChildEntries()).thenReturn(java.util.List.of());
		when(ldapService.getOuAndOuSubTreeDetail(SOURCE)).thenReturn(folder);
		when(ldapService.moveEntry(any(), any(), any())).thenThrow(new LdapException("refused"));

		assertEquals(HttpStatus.EXPECTATION_FAILED, controller.moveEntry(SOURCE, "a", DESTINATION).getStatusCode());
		controller.deleteComputerOu(new LdapEntry[] { folder });

		verify(ldapService).moveEntry(SOURCE, DESTINATION, "agents");
		verify(ldapService).deleteTree(SOURCE, "agents");
	}

	@Test
	void refusedDelete_isNotLoggedAsDone() throws Exception {
		doThrow(new LdapException("refused")).when(ldapService).deleteTree(any(), any());

		assertEquals(HttpStatus.EXPECTATION_FAILED, wire(new ComputerGroupsController()).deleteEntry(SOURCE).getStatusCode());
		verifyNoInteractions(operationLogService);
	}

	private static LdapEntry folder() {
		LdapEntry folder = mock(LdapEntry.class);
		when(folder.getType()).thenReturn(DNType.ORGANIZATIONAL_UNIT);
		when(folder.getDistinguishedName()).thenReturn(SOURCE);
		return folder;
	}
}
