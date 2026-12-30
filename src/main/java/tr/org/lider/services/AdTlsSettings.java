package tr.org.lider.services;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import org.apache.directory.ldap.client.api.LdapConnectionConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tr.org.lider.utils.CertificateNames;

/**
 * TLS of the connection of Lider to Active Directory, from the AD settings of c_config:
 * <ul>
 * <li>adCaCertificate given: only these CA certificates are trusted, and the certificate of AD must name adHostName
 * (adIpAddress when it is empty) in its subjectAltName. The library (Apache LDAP API 1.0.0-M20) checks no name, so
 * the trust manager does.</li>
 * <li>no CA, adAllowSelfSignedCert on: any certificate is trusted, as before.</li>
 * <li>no CA, adAllowSelfSignedCert off: the Java trust store, as before; the name is not checked.</li>
 * <li>adUseSSL and adUseTLS off: not encrypted, as before.</li>
 * </ul>
 * With SSL or StartTLS the connection uses TLS 1.2 (see PROTOCOL).
 */
public final class AdTlsSettings {

	public enum Mode {
		/** adUseSSL and adUseTLS are off: not encrypted */
		PLAIN,
		/** the CA of AD is given: only it is trusted and the certificate must be for the AD host name */
		VERIFIED,
		/** no CA and adAllowSelfSignedCert: any certificate is trusted */
		TRUST_ALL,
		/** no CA, adAllowSelfSignedCert off: the Java trust store, no name check */
		JAVA_TRUST
	}

	/** Most CA certificate text accepted in the settings */
	public static final int MAX_CA_LENGTH = 64 * 1024;

	/**
	 * TLS version of the AD connection. The TLS layer of the library (Apache MINA of 2013) loses an answer of the
	 * server now and then after a TLS 1.3 handshake (measured: about every second connection waits for the time-out
	 * and fails, with any trust); with TLS 1.2 it does not. TLS 1.0 and 1.1 are disabled by Java itself.
	 */
	static final String PROTOCOL = "TLSv1.2";

	private static final Logger logger = LoggerFactory.getLogger(AdTlsSettings.class);
	/** what was last logged about the settings and about a refused certificate, so each is logged once */
	private static final AtomicReference<String> loggedSettings = new AtomicReference<>();
	private static final AtomicReference<String> loggedRefusal = new AtomicReference<>();

	private final Mode mode;
	private final boolean useSsl;
	private final boolean useTls;
	private final String name;
	private final TrustManager[] trustManagers;
	private final AtomicReference<String> refusal = new AtomicReference<>();

	private AdTlsSettings(Mode mode, boolean useSsl, boolean useTls, String name, String caPem) {
		this.mode = mode;
		this.useSsl = useSsl;
		this.useTls = useTls;
		this.name = name;
		this.trustManagers = trustManagers(mode, name, caPem);
	}

	/**
	 * Settings of one AD connection. hostName and ipAddress are adHostName and adIpAddress; the certificate must be
	 * for hostName, for ipAddress when hostName is empty.
	 */
	public static AdTlsSettings of(String caPem, String hostName, String ipAddress, Boolean useSsl, Boolean useTls,
			Boolean allowSelfSigned) {
		boolean ssl = Boolean.TRUE.equals(useSsl);
		boolean tls = Boolean.TRUE.equals(useTls);
		String name = hostName != null && !hostName.isBlank() ? hostName.trim() : ipAddress == null ? "" : ipAddress.trim();
		Mode mode;
		if (!ssl && !tls) {
			mode = Mode.PLAIN;
		} else if (caPem != null && !caPem.isBlank()) {
			mode = Mode.VERIFIED;
		} else if (Boolean.TRUE.equals(allowSelfSigned)) {
			mode = Mode.TRUST_ALL;
		} else {
			mode = Mode.JAVA_TRUST;
		}
		return new AdTlsSettings(mode, ssl, tls, name, caPem);
	}

	public Mode mode() {
		return mode;
	}

	/** Name the certificate of AD must be for (VERIFIED) */
	public String name() {
		return name;
	}

	/** Sets SSL or StartTLS, the TLS version and the trust of config */
	public void applyTo(LdapConnectionConfig config) {
		config.setUseSsl(useSsl);
		config.setUseTls(useTls);
		if (useSsl || useTls) {
			config.setSslProtocol(PROTOCOL);
		}
		if (trustManagers != null) {
			config.setTrustManagers(trustManagers);
		}
	}

	/** Why the certificate of AD was last refused on a connection with these settings, null when it was not */
	public String refusal() {
		return refusal.get();
	}

	/** Logs the mode when it differs from what was last logged: once, not on every connection */
	public void logOnChange() {
		String line = mode + " " + name;
		if (line.equals(loggedSettings.getAndSet(line))) {
			return;
		}
		switch (mode) {
		case PLAIN:
			logger.warn("AD connection is not encrypted: the AD administrator password crosses the network in clear "
					+ "text. Turn on SSL or TLS and give the CA certificate of AD in the directory server settings");
			break;
		case TRUST_ALL:
			logger.warn("AD connection trusts any certificate (adAllowSelfSignedCert): give the CA certificate of AD "
					+ "in the directory server settings so that the certificate of AD is verified");
			break;
		case JAVA_TRUST:
			logger.info("AD connection verifies the certificate of AD with the Java trust store; the name in it is "
					+ "not checked. Give the CA certificate of AD in the directory server settings to check it");
			break;
		default:
			logger.info("AD connection verifies the certificate of AD with the CA certificate of the settings, for {}",
					name);
		}
	}

	/**
	 * Certificates of pem: one or more PEM blocks. CertificateException when there is none, the text cannot be read
	 * or it is longer than MAX_CA_LENGTH.
	 */
	public static List<X509Certificate> certificates(String pem) throws CertificateException {
		if (pem == null || pem.isBlank()) {
			throw new CertificateException("no certificate");
		}
		if (pem.length() > MAX_CA_LENGTH) {
			throw new CertificateException("longer than " + MAX_CA_LENGTH + " characters");
		}
		List<X509Certificate> result = new ArrayList<>();
		for (Certificate certificate : CertificateFactory.getInstance("X.509")
				.generateCertificates(new ByteArrayInputStream(pem.trim().getBytes(StandardCharsets.US_ASCII)))) {
			result.add((X509Certificate) certificate);
		}
		if (result.isEmpty()) {
			throw new CertificateException("no certificate");
		}
		return result;
	}

	private TrustManager[] trustManagers(Mode mode, String name, String caPem) {
		switch (mode) {
		case VERIFIED:
			try {
				KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
				store.load(null, null);
				int i = 0;
				for (X509Certificate certificate : certificates(caPem)) {
					store.setCertificateEntry("ad-ca-" + i++, certificate);
				}
				return new TrustManager[] { new Checking(javaTrust(store), name) };
			} catch (Exception e) {
				String reason = "the CA certificate of AD in the settings cannot be read: " + e.getMessage();
				logger.error("{}: Lider trusts no AD server until it is fixed", reason);
				return new TrustManager[] { new Checking(null, reason) };
			}
		case TRUST_ALL:
			return new TrustManager[] { new TrustingAll() };
		case JAVA_TRUST:
			// the library trusts the Java store itself: the same trust, but a refusal is known
			try {
				return new TrustManager[] { new Checking(javaTrust(null), null) };
			} catch (GeneralSecurityException e) {
				return null;
			}
		default:
			return null;
		}
	}

	private static X509TrustManager javaTrust(KeyStore store) throws GeneralSecurityException {
		TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
		factory.init(store);
		for (TrustManager manager : factory.getTrustManagers()) {
			if (manager instanceof X509TrustManager) {
				return (X509TrustManager) manager;
			}
		}
		throw new GeneralSecurityException("no X509TrustManager");
	}

	/**
	 * Verifies the chain with trust, then that the certificate is for name (no name check when name is null). With
	 * no trust it refuses every certificate, name being the reason.
	 */
	private final class Checking implements X509TrustManager {
		private final X509TrustManager trust;
		private final String name;

		Checking(X509TrustManager trust, String name) {
			this.trust = trust;
			this.name = name;
		}

		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
			throw new CertificateException("Lider does not take connections from AD");
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
			try {
				if (trust == null) {
					throw new CertificateException(name);
				}
				trust.checkServerTrusted(chain, authType);
				if (name != null && !CertificateNames.names(chain[0], name)) {
					throw new CertificateException("the certificate of AD (" + chain[0].getSubjectX500Principal()
							+ ") is not for " + name + ": set the AD host name to a name in it");
				}
			} catch (CertificateException e) {
				refused(e.getMessage());
				throw e;
			}
		}

		@Override
		public X509Certificate[] getAcceptedIssuers() {
			return trust == null ? new X509Certificate[0] : trust.getAcceptedIssuers();
		}
	}

	private void refused(String reason) {
		refusal.set(reason);
		if (!reason.equals(loggedRefusal.getAndSet(reason))) {
			logger.error("Certificate of AD refused: {}", reason);
		}
	}

	/** Trusts any certificate: adAllowSelfSignedCert without a CA, as before */
	private static final class TrustingAll implements X509TrustManager {
		@Override
		public X509Certificate[] getAcceptedIssuers() {
			return new X509Certificate[0];
		}

		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType) {
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType) {
		}
	}
}
