package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.constant.RoleConstants;
import tr.org.lider.controllers.CommandController;
import tr.org.lider.controllers.UpdateScheduledTask;
import tr.org.lider.entities.CommandExecutionImpl;
import tr.org.lider.entities.CommandExecutionResultImpl;
import tr.org.lider.entities.CommandImpl;
import tr.org.lider.entities.PluginTask;
import tr.org.lider.entities.TaskImpl;
import tr.org.lider.ldap.DNType;
import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.messaging.messages.ILiderMessage;
import tr.org.lider.repositories.TaskRepository;
import tr.org.lider.security.User;

/** Only the sender of a task and admins read its result, change its schedule or cancel it */
@ExtendWith(MockitoExtension.class)
class TaskOwnershipTest {

	private static final String CRON = "0 3 * * *";

	@Mock
	private IMessagingService messagingService;
	@Mock
	private CommandService commandService;
	@Mock
	private OperationLogService operationLogService;
	@Mock
	private TaskRepository taskRepository;
	@Mock
	private PluginTaskService pluginTaskService;

	private final UpdateScheduledTask schedule = new UpdateScheduledTask();
	private final CommandController results = new CommandController();

	@BeforeEach
	void setUp() {
		TaskAccessService access = new TaskAccessService();
		ReflectionTestUtils.setField(access, "pluginTaskService", pluginTaskService);
		ScheduledTaskService service = new ScheduledTaskService();
		ReflectionTestUtils.setField(service, "messagingService", messagingService);
		ReflectionTestUtils.setField(service, "commandService", commandService);
		ReflectionTestUtils.setField(service, "operationLogService", operationLogService);
		ReflectionTestUtils.setField(service, "taskRepository", taskRepository);
		ReflectionTestUtils.setField(service, "taskAccessService", access);
		schedule.scheduledTaskService = service;
		ReflectionTestUtils.setField(results, "commandService", commandService);
		ReflectionTestUtils.setField(results, "taskAccessService", access);
		PluginTask script = new PluginTask();
		script.setRole(RoleConstants.ROLE_SCRIPT);
		lenient().when(pluginTaskService.findPluginTaskByCommandID("EXECUTE_SCRIPT")).thenReturn(List.of(script));
	}

	@AfterEach
	void logout() {
		SecurityContextHolder.clearContext();
	}

	private static void login(String uid, String... roles) {
		// the name typed at login may have another case than the uid
		User user = new User(uid.toUpperCase(), "", uid, "", "uid=" + uid, List.of(roles), null);
		SecurityContextHolder.getContext()
				.setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
	}

	private CommandImpl script(String owner, String cron, boolean cancelled) throws Exception {
		TaskImpl task = new TaskImpl(7L, null, "EXECUTE_SCRIPT", new HashMap<>(), cancelled, cron, new Date(), null,
				false);
		CommandImpl command = new CommandImpl(5L, null, task, List.of("cn=pc1"), DNType.AHENK, List.of("pc1"), owner,
				null, null, new Date(), null, false, false);
		lenient().when(commandService.getCommand(5L)).thenReturn(command);
		return command;
	}

	private void assertNothingDone() {
		verifyNoInteractions(messagingService, operationLogService, taskRepository);
	}

	@Test
	void otherOperator_canNotChangeOrCancel() throws Exception {
		CommandImpl command = script("yonetici", CRON, false);
		login("operator", RoleConstants.ROLE_COMPUTERS, RoleConstants.ROLE_SCRIPT);

		ResponseEntity<?> update = schedule.updateScheduledTask(5L, "* * * * *");
		ResponseEntity<?> cancel = schedule.cancelScheduledTask(5L);

		assertEquals(HttpStatus.FORBIDDEN, update.getStatusCode());
		assertNull(update.getBody());
		assertEquals(HttpStatus.FORBIDDEN, cancel.getStatusCode());
		assertNull(cancel.getBody());
		assertEquals(CRON, command.getTask().getCronExpression());
		assertNothingDone();
	}

	@Test
	void owner_changesAndCancels() throws Exception {
		CommandImpl command = script("operator", CRON, false);
		login("operator", RoleConstants.ROLE_COMPUTERS, RoleConstants.ROLE_SCRIPT);

		assertEquals(HttpStatus.OK, schedule.updateScheduledTask(5L, "0 4 * * *").getStatusCode());
		assertEquals("0 4 * * *", command.getTask().getCronExpression());
		assertEquals(HttpStatus.OK, schedule.cancelScheduledTask(5L).getStatusCode());
		assertTrue(command.getTask().isDeleted());
	}

	@Test
	void ownerWithoutTheRoleAnyMore_onlyCancels() throws Exception {
		CommandImpl command = script("operator", CRON, false);
		login("operator", RoleConstants.ROLE_COMPUTERS);

		assertEquals(HttpStatus.FORBIDDEN, schedule.updateScheduledTask(5L, "* * * * *").getStatusCode());
		assertNothingDone();
		assertEquals(HttpStatus.OK, schedule.cancelScheduledTask(5L).getStatusCode());
		assertTrue(command.getTask().isDeleted());
	}

	@Test
	void admin_changesTheTaskOfAnother() throws Exception {
		script("operator", CRON, false);
		login("yonetici", RoleConstants.ROLE_ADMIN);

		assertEquals(HttpStatus.OK, schedule.updateScheduledTask(5L, "0 4 * * *").getStatusCode());
		verify(messagingService).sendMessage(any(ILiderMessage.class));
	}

	@Test
	void finishedOrCancelledTask_isNotScheduledAgain() throws Exception {
		login("yonetici", RoleConstants.ROLE_ADMIN);
		script("yonetici", null, false);
		assertEquals(HttpStatus.CONFLICT, schedule.updateScheduledTask(5L, CRON).getStatusCode());
		assertEquals(HttpStatus.CONFLICT, schedule.cancelScheduledTask(5L).getStatusCode());

		script("yonetici", CRON, true);
		assertEquals(HttpStatus.CONFLICT, schedule.updateScheduledTask(5L, CRON).getStatusCode());
		assertEquals(HttpStatus.CONFLICT, schedule.cancelScheduledTask(5L).getStatusCode());
		assertNothingDone();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " " })
	void emptyCronExpression_isRefused(String cron) throws Exception {
		script("yonetici", CRON, false);
		login("yonetici", RoleConstants.ROLE_ADMIN);

		assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, schedule.updateScheduledTask(5L, cron).getStatusCode());
		assertNothingDone();
	}

	@Test
	void unknownTask_looksLikeTheTaskOfAnother() {
		login("operator", RoleConstants.ROLE_COMPUTERS);

		assertEquals(HttpStatus.FORBIDDEN, schedule.updateScheduledTask(99L, CRON).getStatusCode());
		assertEquals(HttpStatus.FORBIDDEN, schedule.cancelScheduledTask(99L).getStatusCode());
		assertEquals(HttpStatus.FORBIDDEN, results.getCommandExecutionResult(99L).getStatusCode());

		login("yonetici", RoleConstants.ROLE_ADMIN);
		assertEquals(HttpStatus.NOT_FOUND, results.getCommandExecutionResult(99L).getStatusCode());
	}

	@Test
	void result_isReadByItsOwnerAndAdmins() throws Exception {
		CommandExecutionImpl execution = new CommandExecutionImpl();
		execution.setCommand(script("yonetici", null, false));
		CommandExecutionResultImpl result = new CommandExecutionResultImpl();
		result.setCommandExecution(execution);
		result.setResponseData("secret".getBytes());
		when(commandService.getCommandExecutionResultByID(9L)).thenReturn(result);

		login("operator", RoleConstants.ROLE_COMPUTERS);
		ResponseEntity<CommandExecutionResultImpl> refused = results.getCommandExecutionResult(9L);
		assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
		assertFalse(refused.hasBody());

		login("yonetici", RoleConstants.ROLE_COMPUTERS);
		assertEquals("secret", results.getCommandExecutionResult(9L).getBody().getResponseDataStr());
		login("baska", RoleConstants.ROLE_ADMIN);
		assertEquals("secret", results.getCommandExecutionResult(9L).getBody().getResponseDataStr());
	}
}
