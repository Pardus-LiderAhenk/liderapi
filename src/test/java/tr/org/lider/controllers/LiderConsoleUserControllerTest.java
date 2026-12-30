package tr.org.lider.controllers;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Collections;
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
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tr.org.lider.constant.RoleConstants;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.security.CustomPasswordEncoder;
import tr.org.lider.security.User;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.OperationLogService;
import tr.org.lider.services.SessionRevocationService;

@ExtendWith(MockitoExtension.class)
class LiderConsoleUserControllerTest {

	private static final String USERS = "ou=Users,dc=liderahenk,dc=org";
	private static final String USER_DN = "uid=user1,ou=Users,dc=liderahenk,dc=org";
	private static final String ADMIN_DN = "uid=lider_console,ou=Users,dc=liderahenk,dc=org";

	@Mock
	private LDAPServiceImpl ldapService;

	@Mock
	private ConfigurationService configurationService;

	@Mock
	private OperationLogService operationLogService;

	@Mock
	private CustomPasswordEncoder customPasswordEncoder;

	@Mock
	private CustomPasswordEncoder encoder;

	@Mock
	private SessionRevocationService sessionRevocationService;

	@InjectMocks
	private LiderConsoleUserController controller;

	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
		lenient().when(configurationService.getUserLdapBaseDn()).thenReturn(USERS);
	}

	@AfterEach
	void tearDown() {
		SecurityContextHolder.clearContext();
	}

	private void loginAs(String uid, String dn, String... roles) {
		User user = new User();
		user.setUsername(uid);
		user.setDn(dn);
		user.setRoles(List.of(roles));
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
	}

	private void currentPasswordIs(String password) throws Exception {
		LdapEntry entry = new LdapEntry();
		entry.setUserPassword("{ARGON2}stored");
		when(ldapService.findSubEntries(eq(USERS), contains("(uid=user1)"), any(String[].class), any())).thenReturn(List.of(entry));
		lenient().when(encoder.matches(password, "{ARGON2}stored")).thenReturn(true);
	}

	private void storedMailIs(String mail) throws Exception {
		LdapEntry entry = new LdapEntry();
		entry.setAttributes(Map.of("mail", mail));
		when(ldapService.findSubEntries(eq(USER_DN), anyString(), any(String[].class), any())).thenReturn(List.of(entry));
	}

	private ResultActions changePassword(String dn, String currentPassword) throws Exception {
		String current = currentPassword == null ? "" : ",\"currentPassword\":\"" + currentPassword + "\"";
		return mockMvc.perform(post("/api/lider-console/update-password").contentType(MediaType.APPLICATION_JSON)
				.content("{\"distinguishedName\":\"" + dn + "\",\"userPassword\":\"NewPass.123\"" + current + "}"));
	}

	private ResultActions updateProfile(String fields) throws Exception {
		return mockMvc.perform(put("/api/lider-console/update-profile").contentType(MediaType.APPLICATION_JSON)
				.content("{\"distinguishedName\":\"" + USER_DN + "\",\"uid\":\"user1\",\"cn\":\"New\"," + fields + "}"));
	}

	@Test
	void updatePassword_withCurrentPassword_changesItAndClosesSessions() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);
		currentPasswordIs("right");
		when(customPasswordEncoder.encode("NewPass.123")).thenReturn("hash");

		changePassword(USER_DN, "right").andExpect(status().isOk());

		verify(ldapService).updateEntry(USER_DN, "userPassword", "{ARGON2}hash");
		verify(sessionRevocationService).revokeAll("user1");
	}

	@Test
	void updatePassword_wrongCurrentPassword_returns403() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);
		currentPasswordIs("right");

		changePassword(USER_DN, "wrong").andExpect(status().isForbidden());

		verify(ldapService, never()).updateEntry(anyString(), anyString(), anyString());
		verifyNoInteractions(sessionRevocationService);
	}

	@Test
	void updatePassword_withoutCurrentPassword_returns403() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);

		changePassword(USER_DN, null).andExpect(status().isForbidden());

		verify(ldapService, never()).updateEntry(anyString(), anyString(), anyString());
	}

	@ParameterizedTest
	@ValueSource(strings = { ADMIN_DN, "", "not a dn" })
	void updatePassword_otherDn_returns403(String dn) throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER, RoleConstants.ROLE_ADMIN);

		changePassword(dn, "right").andExpect(status().isForbidden());

		verify(ldapService, never()).updateEntry(anyString(), anyString(), anyString());
	}

	@Test
	void updateProfile_newMail_withoutCurrentPassword_returns403AndWritesNothing() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);
		storedMailIs("user1@example.com");

		updateProfile("\"mail\":\"attacker@example.com\"").andExpect(status().isForbidden());

		verify(ldapService, never()).updateEntry(anyString(), anyString(), any());
	}

	@Test
	void updateProfile_newMail_wrongCurrentPassword_returns403() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);
		storedMailIs("user1@example.com");
		currentPasswordIs("right");

		updateProfile("\"mail\":\"attacker@example.com\",\"currentPassword\":\"wrong\"").andExpect(status().isForbidden());

		verify(ldapService, never()).updateEntry(anyString(), anyString(), any());
	}

	@Test
	void updateProfile_newMail_withCurrentPassword_isSaved() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);
		storedMailIs("user1@example.com");
		currentPasswordIs("right");

		updateProfile("\"mail\":\"new@example.com\",\"currentPassword\":\"right\"").andExpect(status().isOk());

		verify(ldapService).updateEntry(USER_DN, "mail", "new@example.com");
	}

	@Test
	void updateProfile_sameMail_needsNoPassword() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);
		storedMailIs("user1@example.com");

		updateProfile("\"mail\":\"user1@example.com\"").andExpect(status().isOk());

		verify(ldapService).updateEntry(USER_DN, "cn", "New");
		verify(ldapService, never()).updateEntry(anyString(), eq("mail"), any());
	}

	@Test
	void updateProfile_otherDn_asUser_returns403() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);

		mockMvc.perform(put("/api/lider-console/update-profile")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"distinguishedName\":\"" + ADMIN_DN + "\",\"mail\":\"attacker@example.com\"}"))
				.andExpect(status().isForbidden());

		verify(ldapService, never()).updateEntry(anyString(), anyString(), anyString());
	}

	@Test
	void matchesPassword_usesSessionUid_notRequestUid() throws Exception {
		loginAs("user1", USER_DN, RoleConstants.ROLE_USER);
		when(ldapService.findSubEntries(eq(USERS), anyString(), any(String[].class), any()))
				.thenReturn(Collections.emptyList());

		mockMvc.perform(post("/api/lider-console/matches-password")
				.param("uid", "lider_console")
				.param("userPassword", "guess"))
				.andExpect(status().isExpectationFailed());

		verify(ldapService).findSubEntries(eq(USERS), contains("(uid=user1)"), any(String[].class), any());
	}
}
