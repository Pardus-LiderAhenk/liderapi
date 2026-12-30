package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.models.ConfigParams;
import tr.org.lider.security.CustomPasswordEncoder;
import tr.org.lider.security.User;
import tr.org.lider.services.CommandService;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.OperationLogService;
import tr.org.lider.services.SessionRevocationService;
import tr.org.lider.services.UserService;

/**
 * Checks @Secured rules of UserController through the same interceptor that
 * {@code @EnableMethodSecurity(securedEnabled = true)} uses. Method-level
 * {@code @Secured(ROLE_ADMIN)} must override the class-level {ROLE_ADMIN, ROLE_USERS}.
 */
@ExtendWith(MockitoExtension.class)
class UserControllerSecuredTest {

	private static final String TARGET_DN = "uid=lider_console,ou=Users,dc=liderahenk,dc=org";

	@Mock
	private LDAPServiceImpl ldapService;

	@Mock
	private UserService userService;

	@Mock
	private ConfigurationService configurationService;

	@Mock
	private CommandService commandService;

	@Mock
	private CustomPasswordEncoder customPasswordEncoder;

	@Mock
	private OperationLogService operationLogService;

	@Mock
	private SessionRevocationService sessionRevocationService;

	@InjectMocks
	private UserController controller;

	private UserController securedController;

	@BeforeEach
	void setUp() {
		ProxyFactory factory = new ProxyFactory(controller);
		factory.setProxyTargetClass(true);
		factory.addAdvisor(AuthorizationManagerBeforeMethodInterceptor.secured());
		securedController = (UserController) factory.getProxy();
	}

	@AfterEach
	void tearDown() {
		SecurityContextHolder.clearContext();
	}

	private void loginAs(String... roles) {
		User user = new User();
		user.setUsername("user1");
		user.setDn("uid=user1,ou=Users,dc=liderahenk,dc=org");
		user.setRoles(List.of(roles));
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
	}

	private static LdapEntry entry() {
		LdapEntry entry = new LdapEntry();
		entry.setDistinguishedName(TARGET_DN);
		entry.setUserPassword("NewPass.123");
		entry.setMail("attacker@example.com");
		return entry;
	}

	@Test
	void updateUserPassword_asRoleUsers_isDenied() throws Exception {
		loginAs(RoleConstants.ROLE_USER, RoleConstants.ROLE_USERS);

		assertThrows(AccessDeniedException.class, () -> securedController.updateUserPassword(entry()));
		verify(ldapService, never()).updateEntry(anyString(), anyString(), anyString());
	}

	@Test
	void editUser_asRoleUsers_isDenied() throws Exception {
		loginAs(RoleConstants.ROLE_USER, RoleConstants.ROLE_USERS);

		assertThrows(AccessDeniedException.class, () -> securedController.editUser(entry()));
		verify(ldapService, never()).updateEntry(anyString(), anyString(), anyString());
	}

	@Test
	void updateUserPassword_asAdmin_isAllowed() throws Exception {
		loginAs(RoleConstants.ROLE_USER, RoleConstants.ROLE_ADMIN);
		LdapEntry target = new LdapEntry();
		target.setUid("lider_console");
		when(ldapService.findSubEntries(eq(TARGET_DN), anyString(), any(String[].class), any()))
				.thenReturn(List.of(target));

		assertEquals(HttpStatus.OK, securedController.updateUserPassword(entry()).getStatusCode());
		verify(ldapService).updateEntry(eq(TARGET_DN), eq("userPassword"), anyString());
		verify(sessionRevocationService).revokeAll("lider_console");
	}

	@Test
	void updateUserPassword_ofOwnEntry_isRefused() throws Exception {
		loginAs(RoleConstants.ROLE_USER, RoleConstants.ROLE_ADMIN);
		LdapEntry own = entry();
		own.setDistinguishedName("UID=user1, ou=Users,dc=liderahenk,dc=org");

		assertEquals(HttpStatus.FORBIDDEN, securedController.updateUserPassword(own).getStatusCode());
		verify(ldapService, never()).updateEntry(anyString(), anyString(), anyString());
	}

	@Test
	void otherMethod_asRoleUsers_stillAllowedByClassRule() {
		loginAs(RoleConstants.ROLE_USER, RoleConstants.ROLE_USERS);
		when(configurationService.getConfigParams()).thenReturn(new ConfigParams());

		assertEquals(HttpStatus.OK, securedController.getConfigParams().getStatusCode());
	}
}
