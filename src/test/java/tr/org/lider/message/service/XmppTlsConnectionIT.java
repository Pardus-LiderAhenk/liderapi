package tr.org.lider.message.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jivesoftware.smack.AbstractConnectionListener;
import org.jivesoftware.smack.XMPPConnection;
import org.jivesoftware.smack.tcp.XMPPTCPConnection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.services.ConfigurationService;

/**
 * Lider's own XMPP connection code (XMPPMessagingService) against a real XMPP server. mvn test does not run it:
 * lider-ahenk-installer tests/integration/lider_xmpp_tls_test.sh starts ejabberd 19.09.1 and runs it with
 * <ul>
 * <li>-Dxmpp.it.host, -Dxmpp.it.service, -Dxmpp.it.user, -Dxmpp.it.password: the server and Lider's account</li>
 * <li>-Dxmpp.it.ca, -Dxmpp.it.tls: lider.xmpp.ca-file and lider.xmpp.tls</li>
 * <li>-Dxmpp.it.use-ssl: xmppUseSsl of c_config, with xmppAllowSelfSignedCert (default false)</li>
 * <li>-Dxmpp.it.expect: secure (logged in over TLS), plain (logged in without TLS) or none (not logged in)</li>
 * <li>-Dxmpp.it.restart: command restarting the server; Lider must log in again the same way</li>
 * <li>-Dxmpp.it.report: file the outcomes are added to ("sonuc secure|plain|none", "yeniden ..."), before they
 * are checked, so the script shows what happened</li>
 * </ul>
 */
@EnabledIfSystemProperty(named = "xmpp.it.host", matches = ".+")
class XmppTlsConnectionIT {

	private static String property(String name, String fallback) {
		return System.getProperty("xmpp.it." + name, fallback);
	}

	private static void report(String line) throws IOException {
		System.out.println("XMPP-IT " + line);
		String file = property("report", "");
		if (!file.isEmpty()) {
			Files.writeString(Path.of(file), line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
	}

	private static String outcome(XMPPTCPConnection connection) {
		if (connection == null || !connection.isAuthenticated()) {
			return "none";
		}
		return connection.isSecureConnection() ? "secure" : "plain";
	}

	@Test
	void liderConnectsAsConfigured() throws Exception {
		boolean useSsl = Boolean.parseBoolean(property("use-ssl", "false"));
		ConfigurationService configuration = mock(ConfigurationService.class);
		when(configuration.getXmppHost()).thenReturn(property("host", null));
		when(configuration.getXmppPort()).thenReturn(Integer.valueOf(property("port", "5222")));
		when(configuration.getXmppServiceName()).thenReturn(property("service", "im.liderahenk.org"));
		when(configuration.getXmppUsername()).thenReturn(property("user", "lider_sunucu"));
		when(configuration.getXmppPassword()).thenReturn(property("password", null));
		when(configuration.getXmppMaxRetryConnectionCount()).thenReturn(2);
		when(configuration.getXmppPacketReplayTimeout()).thenReturn(10000);
		when(configuration.getXmppPingTimeout()).thenReturn(300);
		when(configuration.getXmppPresencePriority()).thenReturn(1);
		when(configuration.getXmppUseCustomSsl()).thenReturn(false);
		when(configuration.getXmppUseSsl()).thenReturn(useSsl);
		when(configuration.getXmppAllowSelfSignedCert()).thenReturn(useSsl);
		XMPPMessagingService service = new XMPPMessagingService();
		ReflectionTestUtils.setField(service, "configurationService", configuration);
		ReflectionTestUtils.setField(service, "xmppTlsSettings",
				new XmppTlsSettings(property("ca", ""), property("tls", "auto")));
		// init() without addListeners: the subscribers are not needed to connect
		for (String step : new String[] { "setParameters", "createXmppTcpConfiguration", "connect", "login",
				"setServerSettings" }) {
			ReflectionTestUtils.invokeMethod(service, step);
		}
		XMPPTCPConnection connection = service.getConnection();
		try {
			String first = outcome(connection);
			report("sonuc " + first);
			assertEquals(property("expect", "secure"), first);
			String restart = property("restart", "");
			if (!restart.isEmpty() && !"none".equals(first)) {
				CountDownLatch closed = new CountDownLatch(1);
				CountDownLatch loggedIn = new CountDownLatch(1);
				connection.addConnectionListener(new AbstractConnectionListener() {
					@Override
					public void connectionClosedOnError(Exception e) {
						closed.countDown();
					}

					@Override
					public void authenticated(XMPPConnection again, boolean resumed) {
						if (closed.getCount() == 0) {
							loggedIn.countDown();
						}
					}
				});
				Process process = new ProcessBuilder("sh", "-c", restart).inheritIO().start();
				assertTrue(process.waitFor(120, TimeUnit.SECONDS) && process.exitValue() == 0, "restart failed");
				assertTrue(closed.await(30, TimeUnit.SECONDS), "the restart did not close the connection");
				// ReconnectionManager waits a random 2 to 15 seconds, then longer
				assertTrue(loggedIn.await(150, TimeUnit.SECONDS), "Lider did not log in again");
				String again = outcome(connection);
				report("yeniden " + again);
				assertEquals(first, again);
			}
		} finally {
			if (connection != null && connection.isConnected()) {
				connection.disconnect();
			}
		}
		assertFalse(connection != null && connection.isConnected());
	}
}
