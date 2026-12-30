package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.directory.api.ldap.model.exception.LdapException;
import org.apache.directory.api.ldap.model.message.SearchScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.entities.ForgotPasswordImpl;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.mail.EmailService;
import tr.org.lider.security.CustomPasswordEncoder;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.ForgotPasswordService;
import tr.org.lider.services.OperationLogService;
import tr.org.lider.services.SessionRevocationService;

@ExtendWith(MockitoExtension.class)
class ForgotPasswordControllerTest {

	private static final String LIDER_URL = "https://lider.example.com";
	private static final String USERS = "ou=Users,dc=example";

	@Mock private ConfigurationService configurationService;
	@Mock private LDAPServiceImpl ldapService;
	@Mock private EmailService emailService;
	@Mock private ForgotPasswordService forgotPasswordService;
	@Mock private OperationLogService operationLogService;
	@Mock private SessionRevocationService sessionRevocationService;
	@Mock private CustomPasswordEncoder customPasswordEncoder;

	@InjectMocks
	private ForgotPasswordController forgotPasswordController;

	@BeforeEach
	void setup() {
		ReflectionTestUtils.setField(forgotPasswordController, "liderURL", LIDER_URL);
		lenient().when(configurationService.getUserLdapBaseDn()).thenReturn(USERS);
	}

	@Test
	void forgotPasswordSendLink_returnsSameResponseForEveryAccountOutcome() throws Exception {
		Map<String, String> params = Map.of("username", "test-user");
		LdapEntry noMail = new LdapEntry();
		noMail.setAttributes(Map.of());
		LdapEntry withMail = new LdapEntry();
		withMail.setAttributes(Map.of("mail", "user@example.com"));

		// 1: no user, 2: no mail, 3: mail sent, 4: mail send fails, 5: LDAP error, 6: mail config missing
		when(configurationService.isEmailConfigurationComplete()).thenReturn(true, true, true, true, true, false);
		doReturn(List.of(), List.of(noMail), List.of(withMail), List.of(withMail))
				.doThrow(new LdapException("LDAP unavailable"))
				.when(ldapService).findSubEntries(eq(USERS), anyString(), any(String[].class), eq(SearchScope.SUBTREE));
		when(emailService.sendPasswordResetEmail("test-user", "user@example.com", LIDER_URL))
				.thenReturn(true, false);

		ResponseEntity<List<String>> expected = ResponseEntity.ok(List.of(
				"Bu hesap parola sıfırlamaya uygunsa kayıtlı e-posta adresine bir bağlantı gönderilecektir."));
		for (int attempt = 0; attempt < 6; attempt++) {
			assertEquals(expected, forgotPasswordController.forgotPasswordSendLink(params));
		}
		verify(emailService, times(2)).sendPasswordResetEmail("test-user", "user@example.com", LIDER_URL);
	}

	@Test
	void forgotPasswordSendLink_rejectsMissingOrBlankUsername() {
		assertEquals(HttpStatus.BAD_REQUEST,
				forgotPasswordController.forgotPasswordSendLink(Map.of()).getStatusCode());
		assertEquals(HttpStatus.BAD_REQUEST,
				forgotPasswordController.forgotPasswordSendLink(Map.of("username", " ")).getStatusCode());
		verifyNoInteractions(ldapService, emailService);
	}

	@Test
	void passwordResetSave_closesSessionsOfTheUser() throws Exception {
		ForgotPasswordImpl request = new ForgotPasswordImpl();
		request.setUsername("test-user");
		request.setCreateDate(new Date());
		when(forgotPasswordService.findAllByUUID("uuid")).thenReturn(Optional.of(request));
		LdapEntry user = new LdapEntry();
		user.setDistinguishedName("uid=test-user,dc=example");
		when(ldapService.findSubEntries(eq(USERS), anyString(), any(String[].class), eq(SearchScope.SUBTREE))).thenReturn(List.of(user));

		assertEquals(HttpStatus.OK, forgotPasswordController.passwordResetSave("uuid",
				Map.of("password", "NewPass.123", "repeatPassword", "NewPass.123")).getStatusCode());

		verify(sessionRevocationService).revokeAll("test-user");
	}

	@Test
	void passwordResetSave_accountOutsideTheUserFolder_isNotChanged() throws Exception {
		ForgotPasswordImpl request = new ForgotPasswordImpl();
		request.setUsername("test-user");
		request.setCreateDate(new Date());
		when(forgotPasswordService.findAllByUUID("uuid")).thenReturn(Optional.of(request));
		when(ldapService.findSubEntries(eq(USERS), anyString(), any(String[].class), eq(SearchScope.SUBTREE))).thenReturn(List.of());

		assertEquals(HttpStatus.EXPECTATION_FAILED, forgotPasswordController.passwordResetSave("uuid",
				Map.of("password", "NewPass.123", "repeatPassword", "NewPass.123")).getStatusCode());

		verify(ldapService, never()).updateEntry(any(), any(), any());
		verify(ldapService, never()).findSubEntries(anyString(), any(String[].class), any());
	}
}
