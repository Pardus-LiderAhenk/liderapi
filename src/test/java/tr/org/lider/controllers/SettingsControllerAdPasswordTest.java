package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.models.ConfigParams;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.OperationLogService;

/**
 * The settings page gets no AD password, so a form saved without typing it again must not overwrite the stored one
 */
@ExtendWith(MockitoExtension.class)
class SettingsControllerAdPasswordTest {

	private static final String STORED = "Kayitli-AD-parolasi1";

	@Spy
	private ConfigurationService configurationService = new ConfigurationService();
	@Mock
	private OperationLogService operationLogService;
	@Mock
	private IMessagingService messagingService;

	@InjectMocks
	private SettingsController controller;

	private ConfigParams stored;

	@BeforeEach
	void setUp() {
		stored = new ConfigParams();
		stored.setAdAdminPassword(STORED);
		doReturn(stored).when(configurationService).getConfigParams();
		doAnswer(invocation -> invocation.getArgument(0)).when(configurationService).updateConfigParams(any());
	}

	private ResponseEntity<ConfigParams> save(String adAdminPassword) {
		ConfigParams form = new ConfigParams();
		form.setAdPort("389");
		form.setAdAdminPassword(adAdminPassword);
		return controller.updateLdapSettings(form);
	}

	@Test
	void passwordAsTheTextNull_ofTheConsoleOfBefore_keepsTheStoredPassword() {
		ResponseEntity<ConfigParams> response = save("null");

		assertEquals(HttpStatus.OK, response.getStatusCode());
		assertEquals(STORED, stored.getAdAdminPassword());
		assertNull(response.getBody().getAdAdminPassword());
	}

	@Test
	void emptyPassword_keepsTheStoredPassword() {
		save("");

		assertEquals(STORED, stored.getAdAdminPassword());
	}

	@Test
	void blankPassword_keepsTheStoredPassword() {
		save("   ");

		assertEquals(STORED, stored.getAdAdminPassword());
	}

	@Test
	void formWithoutThePasswordField_keepsTheStoredPassword() {
		save(null);

		assertEquals(STORED, stored.getAdAdminPassword());
	}

	@Test
	void typedPassword_replacesTheStoredPassword_asItIs() {
		save(" Yeni-parola2 ");

		assertEquals(" Yeni-parola2 ", stored.getAdAdminPassword());
	}
}
