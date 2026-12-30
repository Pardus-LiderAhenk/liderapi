package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;

import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.models.ConfigParams;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.OperationLogService;

/**
 * Saving a settings form must not send the service passwords back to the browser: the configurations
 * endpoint leaves them out on purpose (ZA-26122417003, ZA-26122216005).
 */
@ExtendWith(MockitoExtension.class)
class SettingsControllerSecretsTest {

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
		stored.setLdapPassword("ldap-secret");
		stored.setXmppPassword("xmpp-secret");
		stored.setFileServerPassword("file-server-secret");
		stored.setMailPassword("mail-secret");
		stored.setAdAdminPassword("ad-secret");
		stored.setAdPort("389");
		doReturn(stored).when(configurationService).getConfigParams();
		// the database round trip gives the decrypted configuration back, as ConfigurationService does
		doAnswer(invocation -> invocation.getArgument(0)).when(configurationService).updateConfigParams(any());
	}

	private static ConfigParams ldapForm() {
		ConfigParams form = new ConfigParams();
		form.setAdPort("636");
		form.setAdAdminPassword("ad-secret");
		return form;
	}

	static Stream<Arguments> settingsForms() {
		return Stream.of(
				Arguments.of("ldap", (Function<SettingsController, ResponseEntity<ConfigParams>>) c -> c.updateLdapSettings(ldapForm())),
				Arguments.of("xmpp", (Function<SettingsController, ResponseEntity<ConfigParams>>) c -> c.updateXMPPSettings(new ConfigParams())),
				Arguments.of("file-server", (Function<SettingsController, ResponseEntity<ConfigParams>>) c -> c.updateFileServerSettings(new ConfigParams())),
				Arguments.of("email-settings", (Function<SettingsController, ResponseEntity<ConfigParams>>) c -> c.updateEmailSettings(new ConfigParams())),
				Arguments.of("other-settings", (Function<SettingsController, ResponseEntity<ConfigParams>>) c -> c.updateOtherSettings(new ConfigParams())));
	}

	@ParameterizedTest(name = "update/{0}")
	@MethodSource("settingsForms")
	void savingSettingsDoesNotSendThePasswordsBack(String form, Function<SettingsController, ResponseEntity<ConfigParams>> save) {
		ResponseEntity<ConfigParams> response = save.apply(controller);

		assertEquals(200, response.getStatusCode().value());
		ConfigParams body = response.getBody();
		assertNotNull(body);
		assertNull(body.getLdapPassword());
		assertNull(body.getXmppPassword());
		assertNull(body.getFileServerPassword());
		assertNull(body.getMailPassword());
		assertNull(body.getAdAdminPassword());
	}

	@Test
	void savingSettingsStillAnswersWithTheOtherSettings() {
		ResponseEntity<ConfigParams> response = controller.updateLdapSettings(ldapForm());

		assertEquals("636", response.getBody().getAdPort());
	}

	@Test
	void savingSettingsKeepsThePasswordsInTheStoredConfiguration() {
		controller.updateEmailSettings(new ConfigParams());

		ArgumentCaptor<ConfigParams> saved = ArgumentCaptor.forClass(ConfigParams.class);
		verify(configurationService).updateConfigParams(saved.capture());
		assertEquals("ldap-secret", saved.getValue().getLdapPassword());
		assertEquals("xmpp-secret", saved.getValue().getXmppPassword());
		assertEquals("file-server-secret", saved.getValue().getFileServerPassword());
		assertEquals("mail-secret", saved.getValue().getMailPassword());
		assertEquals("ad-secret", saved.getValue().getAdAdminPassword());
		// the cached configuration is not emptied for the response either
		assertEquals("ad-secret", stored.getAdAdminPassword());
	}
}
