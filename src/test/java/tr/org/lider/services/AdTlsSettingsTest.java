package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;

import org.apache.directory.ldap.client.api.LdapConnectionConfig;
import org.junit.jupiter.api.Test;

/**
 * Trust of the AD connection in real handshakes with a local server that shows server.p12 of
 * src/test/resources/xmpp-tls: a certificate of ca.pem for im.liderahenk.org and 192.0.2.10. other-ca.pem is
 * another CA, cn-only.pem names im.liderahenk.org only in its subject.
 */
class AdTlsSettingsTest {

	private static final String HOST = "im.liderahenk.org";
	private static final String ADDRESS = "192.0.2.10";

	static Path resource(String name) {
		try {
			return Path.of(AdTlsSettingsTest.class.getResource("/xmpp-tls/" + name).toURI());
		} catch (URISyntaxException e) {
			throw new IllegalStateException(e);
		}
	}

	static String pem(String name) throws Exception {
		return Files.readString(resource(name));
	}

	/** Context of a server that shows server.p12 */
	static SSLContext serverContext() throws Exception {
		KeyStore keys = KeyStore.getInstance("PKCS12");
		try (InputStream in = Files.newInputStream(resource("server.p12"))) {
			keys.load(in, "test".toCharArray());
		}
		KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		factory.init(keys, "test".toCharArray());
		SSLContext context = SSLContext.getInstance("TLS");
		context.init(factory.getKeyManagers(), null, null);
		return context;
	}

	private static LdapConnectionConfig applied(AdTlsSettings settings) {
		LdapConnectionConfig config = new LdapConnectionConfig();
		settings.applyTo(config);
		return config;
	}

	/**
	 * Handshake with the trust the settings give the LDAP library (as it builds its own SSLContext from the config);
	 * SSLException when the certificate is refused.
	 */
	private static void handshake(AdTlsSettings settings) throws Exception {
		TrustManager[] trust = applied(settings).getTrustManagers();
		SSLContext client = SSLContext.getInstance("TLS");
		client.init(null, trust, null);
		try (SSLServerSocket server = (SSLServerSocket) serverContext().getServerSocketFactory().createServerSocket(0, 1,
				InetAddress.getLoopbackAddress())) {
			CompletableFuture<Void> accepted = CompletableFuture.runAsync(() -> {
				try (SSLSocket socket = (SSLSocket) server.accept()) {
					socket.startHandshake();
					socket.getInputStream().read();
				} catch (Exception e) {
					// the client refused the server: nothing to do
				}
			});
			try (SSLSocket socket = (SSLSocket) client.getSocketFactory().createSocket(InetAddress.getLoopbackAddress(),
					server.getLocalPort())) {
				socket.startHandshake();
			} finally {
				accepted.get(10, TimeUnit.SECONDS);
			}
		}
	}

	@Test
	void ca_rightHostName_verifies() throws Exception {
		AdTlsSettings settings = AdTlsSettings.of(pem("ca.pem"), HOST, "198.51.100.7", true, false, false);

		assertEquals(AdTlsSettings.Mode.VERIFIED, settings.mode());
		assertDoesNotThrow(() -> handshake(settings));
		assertNull(settings.refusal());
	}

	@Test
	void ca_otherHostName_refusesAndSaysWhy() throws Exception {
		AdTlsSettings settings = AdTlsSettings.of(pem("ca.pem"), "dc1.kurum.example", ADDRESS, true, false, false);

		assertThrows(SSLException.class, () -> handshake(settings));
		assertTrue(settings.refusal().contains("dc1.kurum.example"), settings.refusal());
	}

	@Test
	void ca_noHostName_usesTheAddress() throws Exception {
		assertDoesNotThrow(() -> handshake(AdTlsSettings.of(pem("ca.pem"), "", ADDRESS, true, false, false)));
		assertThrows(SSLException.class, () -> handshake(AdTlsSettings.of(pem("ca.pem"), null, "192.0.2.11", true, false, false)));
	}

	@Test
	void otherCa_refuses() throws Exception {
		AdTlsSettings settings = AdTlsSettings.of(pem("other-ca.pem"), HOST, ADDRESS, true, false, false);

		assertThrows(SSLException.class, () -> handshake(settings));
		assertTrue(settings.refusal() != null);
	}

	@Test
	void ca_winsOverTrustingAnyCertificate() throws Exception {
		AdTlsSettings settings = AdTlsSettings.of(pem("other-ca.pem"), HOST, ADDRESS, true, false, true);

		assertEquals(AdTlsSettings.Mode.VERIFIED, settings.mode());
		assertThrows(SSLException.class, () -> handshake(settings));
	}

	@Test
	void severalCertificates_anyOfThemVerifies() throws Exception {
		String both = pem("other-ca.pem") + "\n" + pem("ca.pem");

		assertDoesNotThrow(() -> handshake(AdTlsSettings.of(both, HOST, ADDRESS, true, false, false)));
	}

	@Test
	void caThatCannotBeRead_trustsNoServer_withoutThrowing() {
		AdTlsSettings settings = assertDoesNotThrow(
				() -> AdTlsSettings.of("-----BEGIN CERTIFICATE-----\nbozuk\n-----END CERTIFICATE-----\n", HOST, ADDRESS, true,
						false, true));

		assertEquals(AdTlsSettings.Mode.VERIFIED, settings.mode());
		assertThrows(SSLException.class, () -> handshake(settings));
		assertTrue(settings.refusal().contains("cannot be read"), settings.refusal());
	}

	@Test
	void noCa_trustingAnyCertificate_asBefore() throws Exception {
		AdTlsSettings settings = AdTlsSettings.of(null, "baska.example", ADDRESS, true, false, true);

		assertEquals(AdTlsSettings.Mode.TRUST_ALL, settings.mode());
		assertDoesNotThrow(() -> handshake(settings));
	}

	@Test
	void noCa_notTrustingAnyCertificate_javaTrustStore_asBefore() throws Exception {
		AdTlsSettings settings = AdTlsSettings.of("  ", HOST, ADDRESS, false, true, false);

		assertEquals(AdTlsSettings.Mode.JAVA_TRUST, settings.mode());
		// the test CA is not in the Java trust store
		assertThrows(SSLException.class, () -> handshake(settings));
		assertTrue(settings.refusal() != null);
	}

	@Test
	void sslAndTlsOff_plain_trustUntouched() throws Exception {
		AdTlsSettings settings = AdTlsSettings.of(pem("ca.pem"), HOST, ADDRESS, false, false, true);
		LdapConnectionConfig untouched = new LdapConnectionConfig();
		LdapConnectionConfig config = applied(settings);

		assertEquals(AdTlsSettings.Mode.PLAIN, settings.mode());
		assertFalse(config.isUseSsl());
		assertFalse(config.isUseTls());
		assertEquals(untouched.getTrustManagers().length, config.getTrustManagers().length);
		assertSame(untouched.getTrustManagers()[0].getClass(), config.getTrustManagers()[0].getClass());
	}

	@Test
	void sslAndStartTls_areSetAsGiven() throws Exception {
		LdapConnectionConfig ssl = applied(AdTlsSettings.of(pem("ca.pem"), HOST, ADDRESS, true, false, false));
		LdapConnectionConfig startTls = applied(AdTlsSettings.of(pem("ca.pem"), HOST, ADDRESS, false, true, false));
		LdapConnectionConfig defaults = applied(AdTlsSettings.of(pem("ca.pem"), HOST, ADDRESS, null, null, null));

		assertTrue(ssl.isUseSsl());
		assertFalse(ssl.isUseTls());
		// TLS 1.2: the TLS layer of the library loses answers after TLS 1.3 handshakes (AdServiceTlsTest)
		assertEquals("TLSv1.2", ssl.getSslProtocol());
		assertEquals("TLSv1.2", startTls.getSslProtocol());
		assertEquals(new LdapConnectionConfig().getSslProtocol(), defaults.getSslProtocol());
		assertFalse(startTls.isUseSsl());
		assertTrue(startTls.isUseTls());
		assertFalse(defaults.isUseSsl());
		assertFalse(defaults.isUseTls());
	}

	@Test
	void certificates_readsPemBlocks() throws Exception {
		assertEquals(1, AdTlsSettings.certificates(pem("ca.pem")).size());
		assertEquals(2, AdTlsSettings.certificates(pem("ca.pem") + pem("other-ca.pem")).size());
	}

	@Test
	void certificates_refusesWhatIsNotACertificate() {
		assertThrows(CertificateException.class, () -> AdTlsSettings.certificates(null));
		assertThrows(CertificateException.class, () -> AdTlsSettings.certificates("   "));
		assertThrows(CertificateException.class, () -> AdTlsSettings.certificates("bir sertifika degil"));
		assertThrows(CertificateException.class,
				() -> AdTlsSettings.certificates("-----BEGIN CERTIFICATE-----\nbozuk\n-----END CERTIFICATE-----\n"));
		assertThrows(CertificateException.class, () -> AdTlsSettings.certificates(pem("ca.pem")
				+ "x".repeat(AdTlsSettings.MAX_CA_LENGTH)));
	}
}
