package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;

import tr.org.lider.constant.RoleConstants;
import tr.org.lider.entities.PluginImpl;
import tr.org.lider.entities.PluginTask;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.repositories.PluginTaskRepository;
import tr.org.lider.security.User;
import tr.org.lider.services.AgentService;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.TaskService;
import tr.org.lider.utils.IRestResponse;

/** Role checks of the directory login tasks (ZA-26122416001) */
@ExtendWith(MockitoExtension.class)
class LdapLoginControllerTest {

	@Mock
	private ConfigurationService configurationService;
	@Mock
	private AgentService agentService;
	@Mock
	private LDAPServiceImpl ldapService;
	@Mock
	private TaskService taskService;
	@Mock
	private PluginTaskRepository pluginTaskRepository;

	@InjectMocks
	private LdapLoginController controller;

	private LdapLoginController securedController;

	@BeforeEach
	void setUp() {
		ProxyFactory factory = new ProxyFactory(controller);
		factory.setProxyTargetClass(true);
		factory.addAdvisor(AuthorizationManagerBeforeMethodInterceptor.secured());
		securedController = (LdapLoginController) factory.getProxy();
	}

	@AfterEach
	void tearDown() {
		SecurityContextHolder.clearContext();
	}

	private void loginAs(String... roles) {
		User user = new User();
		user.setUsername("user1");
		user.setRoles(List.of(roles));
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
	}

	private void storedTask(String requestedCommandId, String commandId, String role) {
		PluginTask stored = new PluginTask();
		stored.setCommandId(commandId);
		stored.setRole(role);
		lenient().when(pluginTaskRepository.findByCommandId(requestedCommandId)).thenReturn(List.of(stored));
	}

	private static PluginTask request(String commandId) {
		PluginImpl plugin = new PluginImpl();
		plugin.setName("ldap-login");
		PluginTask request = new PluginTask();
		request.setPlugin(plugin);
		request.setCommandId(commandId);
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("ad_username", "istekten-gelen");
		parameters.put("admin_password", "istekten-gelen");
		request.setParameterMap(parameters);
		return request;
	}

	@ParameterizedTest
	@ValueSource(strings = { "EXECUTE_AD_LOGIN", "EXECUTE_LDAP_LOGIN", "EXECUTE_CANCEL_LDAP_LOGIN" })
	void execute_asRoleComputers_isDenied(String commandId) {
		loginAs(RoleConstants.ROLE_USER, RoleConstants.ROLE_COMPUTERS);
		storedTask(commandId, commandId, RoleConstants.ROLE_LOGIN_MANAGER);

		assertThrows(AccessDeniedException.class, () -> securedController.executeTask(request(commandId), null));
		verify(taskService, never()).execute(any());
	}

	@ParameterizedTest
	@ValueSource(strings = { RoleConstants.ROLE_ADMIN, RoleConstants.ROLE_LOGIN_MANAGER })
	void execute_withRequiredRole_isAllowed(String role) throws Exception {
		loginAs(RoleConstants.ROLE_USER, role);
		storedTask("EXECUTE_LDAP_LOGIN", "EXECUTE_LDAP_LOGIN", RoleConstants.ROLE_LOGIN_MANAGER);
		when(taskService.execute(any())).thenReturn(mock(IRestResponse.class));

		assertEquals(HttpStatus.OK, securedController.executeTask(request("EXECUTE_LDAP_LOGIN"), null).getStatusCode());
	}

	@Test
	void execute_commandOfAnotherRole_isRejected() throws Exception {
		loginAs(RoleConstants.ROLE_USER, RoleConstants.ROLE_LOGIN_MANAGER);
		storedTask("EXECUTE_SCRIPT", "EXECUTE_SCRIPT", RoleConstants.ROLE_SCRIPT);

		assertEquals(HttpStatus.FORBIDDEN, securedController.executeTask(request("EXECUTE_SCRIPT"), null).getStatusCode());
		verify(taskService, never()).execute(any());
	}

	@Test
	void execute_unknownCommand_isRejected() throws Exception {
		loginAs(RoleConstants.ROLE_ADMIN);
		when(pluginTaskRepository.findByCommandId("YOK")).thenReturn(List.of());

		assertEquals(HttpStatus.FORBIDDEN, securedController.executeTask(request("YOK"), null).getStatusCode());
		verify(taskService, never()).execute(any());
	}

	/** The database matches the command id case insensitively */
	@ParameterizedTest
	@ValueSource(strings = { "EXECUTE_AD_LOGIN", "execute_ad_login" })
	void execute_adLogin_usesCredentialsOfTheServer(String commandId) throws Exception {
		loginAs(RoleConstants.ROLE_LOGIN_MANAGER);
		storedTask(commandId, "EXECUTE_AD_LOGIN", RoleConstants.ROLE_LOGIN_MANAGER);
		when(configurationService.getAdAdminUserName()).thenReturn("admin");
		when(configurationService.getAdAdminPassword()).thenReturn("sunucudaki");
		PluginTask request = request(commandId);

		securedController.executeTask(request, null);

		verify(taskService).execute(request);
		assertEquals("EXECUTE_AD_LOGIN", request.getCommandId());
		assertEquals("admin", request.getParameterMap().get("ad_username"));
		assertEquals("sunucudaki", request.getParameterMap().get("admin_password"));
	}

	@Test
	void configurations_asRoleComputers_isStillAllowed() {
		loginAs(RoleConstants.ROLE_USER, RoleConstants.ROLE_COMPUTERS);
		assertEquals(HttpStatus.OK, securedController.getConfigParams().getStatusCode());
	}
}
