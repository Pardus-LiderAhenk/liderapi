package tr.org.lider.message.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Collection;
import java.util.Locale;
import java.util.Optional;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import org.jivesoftware.smack.ConnectionConfiguration.SecurityMode;
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration.Builder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tr.org.lider.utils.CertificateNames;

/**
 * TLS of Lider's own XMPP connection, from lider.properties:
 * <ul>
 * <li>{@code lider.xmpp.ca-file}: CA certificates (PEM) the XMPP server certificate must be signed by. Empty: the
 * connection is not encrypted, as before.</li>
 * <li>{@code lider.xmpp.tls}: {@code auto} uses TLS when the server offers STARTTLS, {@code required} never
 * connects without it. Any other value counts as {@code required}.</li>
 * </ul>
 * The server certificate must name the XMPP service name in its subjectAltName. The xmppUseSsl and
 * xmppUseCustomSsl settings of c_config come first: when one is on, XMPPMessagingService connects as before
 * and these settings are not used.
 */
@Component
public class XmppTlsSettings {

	public enum Mode {
		/** Not encrypted (no CA configured) */
		DISABLED,
		/** TLS when the server offers it, verified with the CA */
		IF_POSSIBLE,
		/** TLS or no connection, verified with the CA */
		REQUIRED
	}

	static final String[] PROTOCOLS = { "TLSv1.2", "TLSv1.3" };

	private static final Logger logger = LoggerFactory.getLogger(XmppTlsSettings.class);

	private final String caFile;
	private final String tls;
	/** CA certificates of caFile the connection trusts, PEM; set when the connection is built */
	private volatile String caCertificates;

	public XmppTlsSettings(@Value("${lider.xmpp.ca-file:}") String caFile, @Value("${lider.xmpp.tls:auto}") String tls) {
		this.caFile = caFile == null ? "" : caFile.trim();
		this.tls = tls == null ? "auto" : tls.trim().toLowerCase(Locale.ROOT);
	}

	public Mode mode() {
		if ("auto".equals(tls) || tls.isEmpty()) {
			return caFile.isEmpty() ? Mode.DISABLED : Mode.IF_POSSIBLE;
		}
		return Mode.REQUIRED;
	}

	/**
	 * Sets the security mode, certificate verification and TLS versions of builder.
	 */
	public Mode apply(Builder builder) {
		Mode mode = mode();
		if (!"auto".equals(tls) && !"required".equals(tls) && !tls.isEmpty()) {
			logger.warn("lider.xmpp.tls={} is not auto or required: the XMPP connection requires TLS", tls);
		}
		if (mode == Mode.DISABLED) {
			builder.setSecurityMode(SecurityMode.disabled);
			logger.warn("XMPP connection is not encrypted: set lider.xmpp.ca-file to the CA of the XMPP server "
					+ "(lider-guvenlik-yukseltme.sh xmpp-tls)");
			return mode;
		}
		builder.setSecurityMode(mode == Mode.REQUIRED ? SecurityMode.required : SecurityMode.ifpossible)
				.setCustomSSLContext(sslContext()).setHostnameVerifier(new ServiceNameVerifier())
				.setEnabledSSLProtocols(PROTOCOLS.clone());
		logger.info("XMPP connection {} and verifies the server certificate with {}",
				mode == Mode.REQUIRED ? "requires TLS" : "uses TLS when the server offers it",
				caFile.isEmpty() ? "the Java trust store" : caFile);
		return mode;
	}

	/**
	 * CA certificates (PEM) of lider.xmpp.ca-file the XMPP connection trusts, for agents to verify the server with
	 * too. Empty before the connection is built, without lider.xmpp.ca-file, when it cannot be read and when
	 * c_config chose the connection (apply was not used). Server certificates in the file are left out.
	 */
	public Optional<String> caCertificates() {
		return Optional.ofNullable(caCertificates);
	}

	/**
	 * Context that trusts the certificates of lider.xmpp.ca-file (the Java trust store when it is empty). A file
	 * that cannot be read or has no certificate trusts no server.
	 */
	SSLContext sslContext() {
		try {
			SSLContext context = SSLContext.getInstance("TLS");
			context.init(null, caFile.isEmpty() ? null : trustManagers(), null);
			return context;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("TLS is not available in this Java", e);
		}
	}

	private TrustManager[] trustManagers() throws GeneralSecurityException {
		try {
			KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
			store.load(null, null);
			Collection<? extends Certificate> certificates;
			try (InputStream in = Files.newInputStream(Path.of(caFile))) {
				certificates = CertificateFactory.getInstance("X.509").generateCertificates(in);
			}
			if (certificates.isEmpty()) {
				throw new CertificateException("no certificate in the file");
			}
			int i = 0;
			for (Certificate certificate : certificates) {
				store.setCertificateEntry("lider-xmpp-ca-" + i++, certificate);
			}
			TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
			factory.init(store);
			caCertificates = pem(certificates);
			return factory.getTrustManagers();
		} catch (IOException | GeneralSecurityException e) {
			String reason = caFile + ": " + (e instanceof NoSuchFileException ? "no such file" : e.getMessage());
			logger.error("CA of the XMPP server cannot be read ({}): Lider trusts no XMPP server until it is fixed",
					reason);
			return new TrustManager[] { new RefusingTrustManager(reason) };
		}
	}

	/** PEM of the CA certificates among certificates, null when there is none */
	private static String pem(Collection<? extends Certificate> certificates) throws CertificateEncodingException {
		Base64.Encoder base64 = Base64.getMimeEncoder(64, new byte[] { '\n' });
		StringBuilder text = new StringBuilder();
		for (Certificate certificate : certificates) {
			if (certificate instanceof X509Certificate && ((X509Certificate) certificate).getBasicConstraints() >= 0) {
				text.append("-----BEGIN CERTIFICATE-----\n").append(base64.encodeToString(certificate.getEncoded()))
						.append("\n-----END CERTIFICATE-----\n");
			}
		}
		return text.length() == 0 ? null : text.toString();
	}

	/** Trusts no certificate: lider.xmpp.ca-file cannot be used. */
	private static final class RefusingTrustManager implements X509TrustManager {
		private final String reason;

		RefusingTrustManager(String reason) {
			this.reason = reason;
		}

		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
			throw new CertificateException("CA of the XMPP server cannot be read: " + reason);
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
			throw new CertificateException("CA of the XMPP server cannot be read: " + reason);
		}

		@Override
		public X509Certificate[] getAcceptedIssuers() {
			return new X509Certificate[0];
		}
	}

	/**
	 * Smack calls it with the XMPP service name after the handshake. The name must be a DNS name or address in the
	 * subjectAltName of the server certificate (the subject is not looked at); a wildcard covers one label.
	 */
	static final class ServiceNameVerifier implements HostnameVerifier {

		@Override
		public boolean verify(String name, SSLSession session) {
			try {
				Certificate[] chain = session.getPeerCertificates();
				return chain.length > 0 && chain[0] instanceof X509Certificate
						&& CertificateNames.names((X509Certificate) chain[0], name);
			} catch (SSLPeerUnverifiedException e) {
				return false;
			}
		}
	}
}
