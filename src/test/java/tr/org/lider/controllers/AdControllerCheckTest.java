package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import tr.org.lider.services.AdService;
import tr.org.lider.services.AdService.AdCheck;
import tr.org.lider.services.AdTlsSettings;

/** "Check AD connection" of the directory server settings uses the TLS settings of the form */
@ExtendWith(MockitoExtension.class)
class AdControllerCheckTest {

	private static final String IP = "192.0.2.35";
	private static final String DN = "CN=Administrator,CN=Users,DC=kurum,DC=example";

	@Mock
	private AdService service;

	@InjectMocks
	private AdController controller;

	private static String pem(String name) throws Exception {
		return Files.readString(Path.of(AdControllerCheckTest.class.getResource("/xmpp-tls/" + name).toURI()));
	}

	private AdTlsSettings checkedWith(AdCheck result, String port, Boolean ssl, Boolean tls, Boolean any, String host,
			String ca, HttpStatus expected) {
		when(service.check(eq(IP), eq(port), eq(DN), eq("ad-secret"), any())).thenReturn(result);
		assertEquals(expected, controller.checkADConnection(IP, port, DN, "ad-secret", ssl, tls, any, host, ca).getStatusCode());
		ArgumentCaptor<AdTlsSettings> settings = ArgumentCaptor.forClass(AdTlsSettings.class);
		verify(service).check(eq(IP), eq(port), eq(DN), eq("ad-secret"), settings.capture());
		return settings.getValue();
	}

	@Test
	void withoutTlsFields_checksInClearText_asBefore() {
		AdTlsSettings settings = checkedWith(AdCheck.CONNECTED, "389", null, null, null, null, null, HttpStatus.OK);

		assertEquals(AdTlsSettings.Mode.PLAIN, settings.mode());
	}

	@Test
	void withTheCaOfTheForm_verifiesForTheHostName() throws Exception {
		AdTlsSettings settings = checkedWith(AdCheck.CONNECTED, "636", true, false, true, "dc1.kurum.example",
				pem("ca.pem"), HttpStatus.OK);

		assertEquals(AdTlsSettings.Mode.VERIFIED, settings.mode());
		assertEquals("dc1.kurum.example", settings.name());
	}

	@Test
	void refusedCertificate_isTold() throws Exception {
		checkedWith(AdCheck.CERTIFICATE_REFUSED, "636", true, false, false, "dc1.kurum.example", pem("ca.pem"),
				HttpStatus.PRECONDITION_FAILED);
	}

	@Test
	void wrongCredentials_andOtherFailures_asBefore() throws Exception {
		checkedWith(AdCheck.WRONG_CREDENTIALS, "389", false, false, false, "", "", HttpStatus.UNAUTHORIZED);
	}

	@Test
	void otherFailure_couldNotConnect() throws Exception {
		checkedWith(AdCheck.FAILED, "389", false, true, true, "", "", HttpStatus.EXPECTATION_FAILED);
	}

	@Test
	void caThatIsNotACertificate_isRefused_beforeConnecting() {
		assertEquals(HttpStatus.BAD_REQUEST, controller.checkADConnection(IP, "636", DN, "ad-secret", true, false, false,
				"dc1.kurum.example", "bir sertifika degil").getStatusCode());
		verify(service, never()).check(anyString(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void missingFields_notAcceptable_asBefore() {
		assertEquals(HttpStatus.NOT_ACCEPTABLE,
				controller.checkADConnection(IP, "636", DN, "", null, null, null, null, null).getStatusCode());
	}
}
