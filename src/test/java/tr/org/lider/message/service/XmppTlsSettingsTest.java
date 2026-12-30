package tr.org.lider.message.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

import org.jivesoftware.smack.ConnectionConfiguration.SecurityMode;
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration;
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration.Builder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Certificates are in src/test/resources/xmpp-tls (made by generate.sh there): server.p12 is a certificate of
 * ca.pem for im.liderahenk.org and 192.0.2.10, wildcard.pem for *.kurum.example, wildcard-tld.pem for *.org,
 * cn-only.pem names im.liderahenk.org only in its subject.
 */
class XmppTlsSettingsTest {

	private static final String SERVICE = "im.liderahenk.org";

	@TempDir
	Path temp;

	static Path resource(String name) {
		try {
			return Path.of(XmppTlsSettingsTest.class.getResource("/xmpp-tls/" + name).toURI());
		} catch (URISyntaxException e) {
			throw new IllegalStateException(e);
		}
	}

	static X509Certificate certificate(String name) throws Exception {
		try (InputStream in = Files.newInputStream(resource(name))) {
			return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
		}
	}

	private static XMPPTCPConnectionConfiguration applied(XmppTlsSettings settings) {
		Builder builder = XMPPTCPConnectionConfiguration.builder().setServiceName(SERVICE).setHost("127.0.0.1")
				.setPort(5222);
		settings.apply(builder);
		return builder.build();
	}

	private static XmppTlsSettings withCa(String tls) {
		return new XmppTlsSettings(resource("ca.pem").toString(), tls);
	}

	/** Session of a TLS connection to a server that shows certificate. */
	private static SSLSession sessionOf(X509Certificate certificate) throws SSLPeerUnverifiedException {
		SSLSession session = mock(SSLSession.class);
		when(session.getPeerCertificates()).thenReturn(new Certificate[] { certificate });
		return session;
	}

	/**
	 * Opens a TLS connection with the settings' context to a local server that shows server.p12, and returns the
	 * session; SSLException when the handshake fails.
	 */
	private static SSLSession handshake(XmppTlsSettings settings) throws Exception {
		KeyStore keys = KeyStore.getInstance("PKCS12");
		try (InputStream in = Files.newInputStream(resource("server.p12"))) {
			keys.load(in, "test".toCharArray());
		}
		KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		factory.init(keys, "test".toCharArray());
		SSLContext serverContext = SSLContext.getInstance("TLS");
		serverContext.init(factory.getKeyManagers(), null, null);
		try (SSLServerSocket server = (SSLServerSocket) serverContext.getServerSocketFactory().createServerSocket(0, 1,
				InetAddress.getLoopbackAddress())) {
			CompletableFuture<Void> accepted = CompletableFuture.runAsync(() -> {
				try (SSLSocket socket = (SSLSocket) server.accept()) {
					socket.startHandshake();
					socket.getInputStream().read();
				} catch (Exception e) {
					// the client refused the server: nothing to do
				}
			});
			try (SSLSocket client = (SSLSocket) settings.sslContext().getSocketFactory()
					.createSocket(InetAddress.getLoopbackAddress(), server.getLocalPort())) {
				client.setEnabledProtocols(XmppTlsSettings.PROTOCOLS);
				client.startHandshake();
				return client.getSession();
			} finally {
				accepted.get(10, TimeUnit.SECONDS);
			}
		}
	}

	@Test
	void ca_auto_usesTlsWhenServerOffersIt_andVerifiesIt() {
		XMPPTCPConnectionConfiguration config = applied(withCa("auto"));

		assertEquals(SecurityMode.ifpossible, config.getSecurityMode());
		assertNotNull(config.getCustomSSLContext());
		assertTrue(config.getHostnameVerifier() instanceof XmppTlsSettings.ServiceNameVerifier);
		assertArrayEquals(new String[] { "TLSv1.2", "TLSv1.3" }, config.getEnabledSSLProtocols());
	}

	@Test
	void ca_required_refusesPlainConnection_andVerifiesServer() {
		XMPPTCPConnectionConfiguration config = applied(withCa("required"));

		assertEquals(SecurityMode.required, config.getSecurityMode());
		assertNotNull(config.getCustomSSLContext());
		assertTrue(config.getHostnameVerifier() instanceof XmppTlsSettings.ServiceNameVerifier);
		assertArrayEquals(new String[] { "TLSv1.2", "TLSv1.3" }, config.getEnabledSSLProtocols());
	}

	@Test
	void tlsValue_ignoresCaseAndSpaces() {
		assertEquals(SecurityMode.required, applied(withCa(" Required ")).getSecurityMode());
		assertEquals(SecurityMode.ifpossible, applied(withCa("AUTO")).getSecurityMode());
	}

	@Test
	void unknownTlsValue_isRequired() {
		assertEquals(XmppTlsSettings.Mode.REQUIRED, withCa("zorunlu").mode());
		assertEquals(SecurityMode.required, applied(withCa("zorunlu")).getSecurityMode());
	}

	@Test
	void noCa_staysPlain_asBefore() {
		XmppTlsSettings settings = new XmppTlsSettings("", "auto");
		XMPPTCPConnectionConfiguration config = applied(settings);

		assertEquals(XmppTlsSettings.Mode.DISABLED, settings.mode());
		assertEquals(SecurityMode.disabled, config.getSecurityMode());
		assertNull(config.getCustomSSLContext());
	}

	@Test
	void noCa_blankSetting_staysPlain() {
		assertEquals(XmppTlsSettings.Mode.DISABLED, new XmppTlsSettings("  ", "auto").mode());
		assertEquals(XmppTlsSettings.Mode.DISABLED, new XmppTlsSettings(null, null).mode());
	}

	@Test
	void noCa_required_verifiesWithJavaTrustStore() {
		XMPPTCPConnectionConfiguration config = applied(new XmppTlsSettings("", "required"));

		assertEquals(SecurityMode.required, config.getSecurityMode());
		assertTrue(config.getHostnameVerifier() instanceof XmppTlsSettings.ServiceNameVerifier);
		assertArrayEquals(new String[] { "TLSv1.2", "TLSv1.3" }, config.getEnabledSSLProtocols());
	}

	@Test
	void rightCa_connects_andServiceNameMatches() throws Exception {
		SSLSession session = handshake(withCa("required"));

		assertTrue(new XmppTlsSettings.ServiceNameVerifier().verify(SERVICE, session));
	}

	@Test
	void wrongCa_doesNotConnect() {
		XmppTlsSettings settings = new XmppTlsSettings(resource("other-ca.pem").toString(), "required");

		assertThrows(SSLException.class, () -> handshake(settings));
	}

	@Test
	void javaTrustStore_doesNotTrustInstallationCa() {
		assertThrows(SSLException.class, () -> handshake(new XmppTlsSettings("", "required")));
	}

	@Test
	void missingCaFile_refusesEveryServer() {
		XmppTlsSettings settings = new XmppTlsSettings(temp.resolve("yok.pem").toString(), "auto");

		assertEquals(XmppTlsSettings.Mode.IF_POSSIBLE, settings.mode());
		assertThrows(SSLException.class, () -> handshake(settings));
	}

	@Test
	void caFileWithoutCertificate_refusesEveryServer() throws Exception {
		Path empty = Files.writeString(temp.resolve("bos.pem"), "not a certificate\n");

		assertThrows(SSLException.class, () -> handshake(new XmppTlsSettings(empty.toString(), "auto")));
	}

	@Test
	void emptyCaFile_refusesEveryServer_andSaysWhy() throws Exception {
		Path empty = Files.writeString(temp.resolve("bos.pem"), "");
		Logger logger = (Logger) LoggerFactory.getLogger(XmppTlsSettings.class);
		ListAppender<ILoggingEvent> log = new ListAppender<>();
		log.start();
		logger.addAppender(log);
		try {
			assertThrows(SSLException.class, () -> handshake(new XmppTlsSettings(empty.toString(), "auto")));
		} finally {
			logger.detachAppender(log);
		}

		assertTrue(log.list.stream().anyMatch(event -> event.getLevel() == Level.ERROR
				&& event.getFormattedMessage().contains("no certificate in the file")), log.list.toString());
	}

	@Test
	void caFileWithSeveralCertificates_trustsEach() throws Exception {
		Path both = temp.resolve("iki.pem");
		Files.writeString(both, Files.readString(resource("other-ca.pem")) + Files.readString(resource("ca.pem")));

		assertNotNull(handshake(new XmppTlsSettings(both.toString(), "required")));
	}

	@Test
	void tls11_isNotOffered() throws Exception {
		SSLSession session = handshake(withCa("required"));

		assertTrue(session.getProtocol().equals("TLSv1.2") || session.getProtocol().equals("TLSv1.3"),
				session.getProtocol());
	}

	@Test
	void caCertificates_areThoseTheConnectionTrusts() throws Exception {
		XmppTlsSettings settings = withCa("auto");
		assertTrue(settings.caCertificates().isEmpty(), "before the connection is built");

		applied(settings);

		assertEquals(Files.readString(resource("ca.pem")).trim(), settings.caCertificates().orElseThrow().trim());
	}

	@Test
	void caCertificates_leaveOutServerCertificates() throws Exception {
		Path both = temp.resolve("ca-ve-sunucu.pem");
		Files.writeString(both, Files.readString(resource("server.pem")) + Files.readString(resource("other-ca.pem"))
				+ Files.readString(resource("ca.pem")));
		XmppTlsSettings settings = new XmppTlsSettings(both.toString(), "required");

		applied(settings);

		assertEquals(Files.readString(resource("other-ca.pem")).trim() + "\n" + Files.readString(resource("ca.pem")).trim(),
				settings.caCertificates().orElseThrow().trim());
	}

	@Test
	void caCertificates_noneWithoutCaFile() throws Exception {
		XmppTlsSettings plain = new XmppTlsSettings("", "auto");
		XmppTlsSettings javaStore = new XmppTlsSettings("", "required");
		XmppTlsSettings broken = new XmppTlsSettings(temp.resolve("yok.pem").toString(), "required");
		XmppTlsSettings serverOnly = new XmppTlsSettings(resource("server.pem").toString(), "required");

		for (XmppTlsSettings settings : new XmppTlsSettings[] { plain, javaStore, broken, serverOnly }) {
			applied(settings);
			assertTrue(settings.caCertificates().isEmpty());
		}
	}

	@Test
	void verifier_acceptsServiceNameAndAddressInSan() throws Exception {
		HostnameVerifier verifier = new XmppTlsSettings.ServiceNameVerifier();
		SSLSession session = sessionOf(certificate("server.pem"));

		assertTrue(verifier.verify(SERVICE, session));
		assertTrue(verifier.verify("im.liderahenk.org.", session));
		assertTrue(verifier.verify("192.0.2.10", session));
	}

	@ParameterizedTest
	@ValueSource(strings = { "liderahenk.org", "x.im.liderahenk.org", "im.liderahenk.org.evil", "192.0.2.11",
			"", "im.liderahenk.or" })
	void verifier_refusesOtherNames(String name) throws Exception {
		assertFalse(new XmppTlsSettings.ServiceNameVerifier().verify(name, sessionOf(certificate("server.pem"))));
	}

	@Test
	void verifier_ignoresCase_inTurkishLocale() throws Exception {
		Locale before = Locale.getDefault();
		Locale.setDefault(Locale.forLanguageTag("tr-TR"));
		try {
			assertTrue(new XmppTlsSettings.ServiceNameVerifier().verify("IM.LIDERAHENK.ORG",
					sessionOf(certificate("server.pem"))));
		} finally {
			Locale.setDefault(before);
		}
	}

	@Test
	void verifier_wildcardCoversOneLabel() throws Exception {
		HostnameVerifier verifier = new XmppTlsSettings.ServiceNameVerifier();
		SSLSession session = sessionOf(certificate("wildcard.pem"));

		assertTrue(verifier.verify("im.kurum.example", session));
		assertFalse(verifier.verify("kurum.example", session));
		assertFalse(verifier.verify("a.im.kurum.example", session));
		assertFalse(verifier.verify(".kurum.example", session));
	}

	@Test
	void verifier_wildcardNeverCoversTopLevelDomain() throws Exception {
		assertFalse(new XmppTlsSettings.ServiceNameVerifier().verify("liderahenk.org",
				sessionOf(certificate("wildcard-tld.pem"))));
	}

	@Test
	void verifier_refusesNameOnlyInSubject() throws Exception {
		assertFalse(new XmppTlsSettings.ServiceNameVerifier().verify(SERVICE, sessionOf(certificate("cn-only.pem"))));
	}

	@Test
	void verifier_refusesUnverifiedSession() throws Exception {
		SSLSession session = mock(SSLSession.class);
		when(session.getPeerCertificates()).thenThrow(new SSLPeerUnverifiedException("no certificate"));

		assertFalse(new XmppTlsSettings.ServiceNameVerifier().verify(SERVICE, session));
	}
}
