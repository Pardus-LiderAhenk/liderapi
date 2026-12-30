package tr.org.lider.message.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.jivesoftware.smack.ConnectionConfiguration.SecurityMode;
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.services.ConfigurationService;

/** Which TLS settings Lider's XMPP connection is built with. */
class XMPPMessagingServiceTlsTest {

	private static XMPPTCPConnectionConfiguration configuration(boolean useCustomSsl, boolean useSsl,
			XmppTlsSettings settings) {
		ConfigurationService configurationService = mock(ConfigurationService.class);
		when(configurationService.getXmppUseCustomSsl()).thenReturn(useCustomSsl);
		when(configurationService.getXmppUseSsl()).thenReturn(useSsl);
		when(configurationService.getXmppAllowSelfSignedCert()).thenReturn(false);
		XMPPMessagingService service = new XMPPMessagingService();
		ReflectionTestUtils.setField(service, "configurationService", configurationService);
		ReflectionTestUtils.setField(service, "xmppTlsSettings", settings);
		ReflectionTestUtils.setField(service, "serviceName", "im.liderahenk.org");
		ReflectionTestUtils.setField(service, "host", "127.0.0.1");
		ReflectionTestUtils.setField(service, "port", 5222);
		ReflectionTestUtils.setField(service, "pingTimeout", 300);
		ReflectionTestUtils.invokeMethod(service, "createXmppTcpConfiguration");
		return (XMPPTCPConnectionConfiguration) ReflectionTestUtils.getField(service, "config");
	}

	private static XmppTlsSettings withCa(String tls) {
		return new XmppTlsSettings(XmppTlsSettingsTest.resource("ca.pem").toString(), tls);
	}

	@Test
	void caConfigured_connectionVerifiesServer() {
		XMPPTCPConnectionConfiguration config = configuration(false, false, withCa("required"));

		assertEquals(SecurityMode.required, config.getSecurityMode());
		assertTrue(config.getHostnameVerifier() instanceof XmppTlsSettings.ServiceNameVerifier);
	}

	@Test
	void noCa_connectionStaysPlain() {
		assertEquals(SecurityMode.disabled, configuration(false, false, new XmppTlsSettings("", "auto"))
				.getSecurityMode());
	}

	@Test
	void xmppUseSsl_keepsTodaysConnection() {
		XMPPTCPConnectionConfiguration config = configuration(false, true, withCa("auto"));

		assertEquals(SecurityMode.required, config.getSecurityMode());
		assertFalse(config.getHostnameVerifier() instanceof XmppTlsSettings.ServiceNameVerifier);
	}

	@Test
	void xmppUseCustomSsl_keepsTodaysConnection() {
		XMPPTCPConnectionConfiguration config = configuration(true, false, withCa("required"));

		assertEquals(SecurityMode.ifpossible, config.getSecurityMode());
		assertFalse(config.getHostnameVerifier() instanceof XmppTlsSettings.ServiceNameVerifier);
	}
}
