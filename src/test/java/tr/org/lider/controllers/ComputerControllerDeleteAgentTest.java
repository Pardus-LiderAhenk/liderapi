package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.apache.directory.api.ldap.model.exception.LdapException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.services.AgentService;
import tr.org.lider.services.CommandService;
import tr.org.lider.services.PluginService;
import tr.org.lider.services.TaskService;
import tr.org.lider.utils.IRestResponse;

/** A client leaves the database, and is told to, only after LDAP accepted the delete */
class ComputerControllerDeleteAgentTest {

	private static final String DN = "cn=pc1,ou=Agents,dc=org";

	private final LDAPServiceImpl ldapService = mock(LDAPServiceImpl.class);
	private final AgentService agentService = mock(AgentService.class);
	private final CommandService commandService = mock(CommandService.class);
	private final TaskService taskService = mock(TaskService.class);
	private final IMessagingService messagingService = mock(IMessagingService.class);
	private final ComputerController controller = new ComputerController();
	private final List<LdapEntry> targets = List.of(mock(LdapEntry.class));

	@BeforeEach
	void setUp() {
		ReflectionTestUtils.setField(controller, "ldapService", ldapService);
		ReflectionTestUtils.setField(controller, "agentService", agentService);
		ReflectionTestUtils.setField(controller, "commandService", commandService);
		ReflectionTestUtils.setField(controller, "taskService", taskService);
		ReflectionTestUtils.setField(controller, "messagingService", messagingService);
		ReflectionTestUtils.setField(controller, "pluginService", mock(PluginService.class));
		AgentImpl agent = mock(AgentImpl.class);
		when(agent.getJid()).thenReturn("pc1");
		when(agentService.findAgentByDn(DN)).thenReturn(List.of(agent));
		when(taskService.findTargets(any())).thenReturn(targets);
		when(taskService.execute(any(), any())).thenReturn(mock(IRestResponse.class));
		when(taskService.execute(any())).thenReturn(mock(IRestResponse.class));
	}

	private void online(boolean online) {
		when(messagingService.isRecipientOnline("pc1")).thenReturn(online);
	}

	@Test
	void refusedDelete_changesNothing() throws Exception {
		online(true);
		doThrow(new LdapException("refused")).when(ldapService).deleteEntry(DN);

		assertEquals(HttpStatus.EXPECTATION_FAILED, controller.deleteAgent(DN, "pc1").getStatusCode());

		verify(agentService, never()).deleteAgent(any());
		verify(taskService, never()).execute(any());
		verify(taskService, never()).execute(any(), any());
		verifyNoInteractions(commandService);
	}

	@Test
	void onlineClient_isFoundBeforeAndToldAfterTheDelete() throws Exception {
		online(true);

		assertEquals(HttpStatus.OK, controller.deleteAgent(DN, "pc1").getStatusCode());

		InOrder order = inOrder(taskService, ldapService, agentService, commandService);
		order.verify(taskService).findTargets(any());
		order.verify(ldapService).deleteEntry(DN);
		order.verify(taskService).execute(any(), same(targets));
		order.verify(agentService).deleteAgent(DN);
		order.verify(commandService).deleteAgentCommands(DN, "pc1");
	}

	@Test
	void offlineClient_isDeletedWithoutATask() throws Exception {
		online(false);

		assertEquals(HttpStatus.OK, controller.deleteAgent(DN, "pc1").getStatusCode());

		verifyNoInteractions(taskService);
		verify(agentService).deleteAgent(DN);
	}

	@Test
	void taskThatFails_doesNotKeepTheDeletedClientInTheDatabase() {
		online(true);
		when(taskService.execute(any(), any())).thenThrow(new IllegalStateException("no connection"));

		assertEquals(HttpStatus.OK, controller.deleteAgent(DN, "pc1").getStatusCode());

		verify(agentService).deleteAgent(DN);
	}
}
