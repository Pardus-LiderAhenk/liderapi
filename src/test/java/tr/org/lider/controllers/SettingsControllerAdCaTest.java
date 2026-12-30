package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.nio.file.Files;
import java.nio.file.Path;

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

/** The CA certificate of AD in the directory server settings */
@ExtendWith(MockitoExtension.class)
class SettingsControllerAdCaTest {

	@Spy
	private ConfigurationService configurationService = new ConfigurationService();
	@Mock
	private OperationLogService operationLogService;
	@Mock
	private IMessagingService messagingService;

	@InjectMocks
	private SettingsController controller;

	private ConfigParams stored;
	private String ca;

	private static String pem(String name) throws Exception {
		return Files.readString(Path.of(SettingsControllerAdCaTest.class.getResource("/xmpp-tls/" + name).toURI()));
	}

	@BeforeEach
	void setUp() throws Exception {
		ca = pem("ca.pem");
		stored = new ConfigParams();
		stored.setAdPort("389");
		stored.setAdCaCertificate(pem("other-ca.pem"));
		// lenient: a refused CA must not even read the configuration
		lenient().doReturn(stored).when(configurationService).getConfigParams();
		lenient().doAnswer(invocation -> invocation.getArgument(0)).when(configurationService).updateConfigParams(any());
	}

	private static ConfigParams form(String adCaCertificate) {
		ConfigParams form = new ConfigParams();
		form.setAdPort("636");
		form.setAdUseSSL(true);
		form.setAdCaCertificate(adCaCertificate);
		return form;
	}

	@Test
	void givenCa_isSaved_andSentBack() {
		ResponseEntity<ConfigParams> response = controller.updateLdapSettings(form(ca));

		assertEquals(HttpStatus.OK, response.getStatusCode());
		assertEquals(ca.trim(), stored.getAdCaCertificate().trim());
		assertEquals(ca.trim(), response.getBody().getAdCaCertificate().trim());
	}

	@Test
	void caThatIsNotACertificate_isRefused_andNothingChanges() {
		String before = stored.getAdCaCertificate();

		ResponseEntity<ConfigParams> response = controller.updateLdapSettings(
				form("-----BEGIN CERTIFICATE-----\nbozuk\n-----END CERTIFICATE-----\n"));

		assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
		assertEquals(before, stored.getAdCaCertificate());
		assertEquals("389", stored.getAdPort());
		verify(configurationService, never()).updateConfigParams(any());
	}

	@Test
	void emptiedCa_isRemoved() {
		controller.updateLdapSettings(form("  "));

		assertNull(stored.getAdCaCertificate());
	}

	@Test
	void formWithoutTheCaField_keepsTheCa() {
		String before = stored.getAdCaCertificate();

		controller.updateLdapSettings(form(null));

		assertEquals(before, stored.getAdCaCertificate());
	}
}
