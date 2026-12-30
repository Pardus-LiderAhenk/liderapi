package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

import org.junit.jupiter.api.Test;

/**
 * The connection check of the AD settings with the LDAP library itself, against a one-connection LDAP server on
 * 127.0.0.1 that shows server.p12 (ca.pem, im.liderahenk.org): over TLS from the start (ldaps), after a StartTLS
 * request, or in clear text. It answers a bind with success and records whether a bind, which carries the
 * password, reached it.
 */
class AdServiceTlsTest {

	private static final String HOST = "im.liderahenk.org";
	private static final String DN = "CN=Administrator,CN=Users,DC=kurum,DC=example";
	private static final String STARTTLS = "1.3.6.1.4.1.1466.20037";

	enum Kind { LDAPS, STARTTLS, PLAIN }

	/** What the server saw: a bind, and whether it came over TLS */
	static final class Seen {
		volatile boolean bind;
		volatile boolean bindOverTls;
	}

	private static AdTlsSettings tls(String ca, String hostName, boolean ssl, boolean startTls) throws Exception {
		return AdTlsSettings.of(ca == null ? null : AdTlsSettingsTest.pem(ca), hostName, "127.0.0.1", ssl, startTls, false);
	}

	/** Runs the check against a server of kind; returns the result and what the server saw. */
	private static Object[] check(Kind kind, AdTlsSettings settings) throws Exception {
		Seen seen = new Seen();
		SSLContext serverContext = AdTlsSettingsTest.serverContext();
		ServerSocket server = kind == Kind.LDAPS
				? serverContext.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress())
				: new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
		try (server) {
			CompletableFuture<Void> served = CompletableFuture.runAsync(() -> serve(server, kind, serverContext, seen));
			AdService.AdCheck result = new AdService().check("127.0.0.1", String.valueOf(server.getLocalPort()), DN,
					"ad-secret", settings);
			try {
				served.get(20, TimeUnit.SECONDS);
			} catch (Exception e) {
				// the server gave up after the client went away
			}
			return new Object[] { result, seen };
		}
	}

	private static void serve(ServerSocket server, Kind kind, SSLContext context, Seen seen) {
		try (Socket accepted = server.accept()) {
			accepted.setSoTimeout(15000);
			Socket socket = accepted;
			boolean overTls = kind == Kind.LDAPS;
			while (true) {
				byte[] message = read(socket.getInputStream());
				if (message == null) {
					return;
				}
				int id = message[2];
				int operation = message[3] & 0xff;
				if (operation == 0x77 && kind == Kind.STARTTLS) {
					write(socket.getOutputStream(), extendedResponse(id));
					SSLSocket upgraded = (SSLSocket) context.getSocketFactory().createSocket(socket, null,
							socket.getPort(), false);
					upgraded.setUseClientMode(false);
					upgraded.startHandshake();
					socket = upgraded;
					overTls = true;
				} else if (operation == 0x60) {
					seen.bind = true;
					seen.bindOverTls = overTls;
					write(socket.getOutputStream(), new byte[] { 0x30, 0x0c, 0x02, 0x01, (byte) id, 0x61, 0x07, 0x0a, 0x01, 0x00,
							0x04, 0x00, 0x04, 0x00 });
				} else if (operation == 0x42) {
					return;
				}
			}
		} catch (IOException e) {
			// the client refused the certificate or went away
		}
	}

	/** Content of one LDAPMessage (after the SEQUENCE header), null at the end */
	private static byte[] read(InputStream in) throws IOException {
		int tag = in.read();
		if (tag < 0) {
			return null;
		}
		int length = in.read();
		if ((length & 0x80) != 0) {
			int bytes = length & 0x7f;
			length = 0;
			for (int i = 0; i < bytes; i++) {
				length = (length << 8) | in.read();
			}
		}
		byte[] content = in.readNBytes(length);
		return content.length == length ? content : null;
	}

	private static void write(OutputStream out, byte[] message) throws IOException {
		out.write(message);
		out.flush();
	}

	private static byte[] extendedResponse(int id) {
		byte[] oid = STARTTLS.getBytes(StandardCharsets.US_ASCII);
		byte[] message = new byte[2 + 3 + 2 + 7 + 2 + oid.length];
		int i = 0;
		message[i++] = 0x30;
		message[i++] = (byte) (message.length - 2);
		message[i++] = 0x02;
		message[i++] = 0x01;
		message[i++] = (byte) id;
		message[i++] = 0x78;
		message[i++] = (byte) (7 + 2 + oid.length);
		for (byte b : new byte[] { 0x0a, 0x01, 0x00, 0x04, 0x00, 0x04, 0x00 }) {
			message[i++] = b;
		}
		message[i++] = (byte) 0x8a;
		message[i++] = (byte) oid.length;
		System.arraycopy(oid, 0, message, i, oid.length);
		return message;
	}

	@Test
	void ldaps_verifiedWithTheCa_binds() throws Exception {
		Object[] r = check(Kind.LDAPS, tls("ca.pem", HOST, true, false));

		assertEquals(AdService.AdCheck.CONNECTED, r[0]);
		assertTrue(((Seen) r[1]).bindOverTls);
	}

	@Test
	void ldaps_otherHostName_refused_passwordNeverSent() throws Exception {
		Object[] r = check(Kind.LDAPS, tls("ca.pem", "dc1.kurum.example", true, false));

		assertEquals(AdService.AdCheck.CERTIFICATE_REFUSED, r[0]);
		assertFalse(((Seen) r[1]).bind);
	}

	@Test
	void ldaps_otherCa_refused_passwordNeverSent() throws Exception {
		Object[] r = check(Kind.LDAPS, tls("other-ca.pem", HOST, true, false));

		assertEquals(AdService.AdCheck.CERTIFICATE_REFUSED, r[0]);
		assertFalse(((Seen) r[1]).bind);
	}

	@Test
	void startTls_verifiedWithTheCa_bindsOverTls() throws Exception {
		Object[] r = check(Kind.STARTTLS, tls("ca.pem", HOST, false, true));

		assertEquals(AdService.AdCheck.CONNECTED, r[0]);
		assertTrue(((Seen) r[1]).bindOverTls);
	}

	@Test
	void startTls_otherHostName_refused_passwordNeverSent() throws Exception {
		Object[] r = check(Kind.STARTTLS, tls("ca.pem", "dc1.kurum.example", false, true));

		assertEquals(AdService.AdCheck.CERTIFICATE_REFUSED, r[0]);
		assertFalse(((Seen) r[1]).bind);
	}

	@Test
	void noTlsSettings_bindsInClearText_asBefore() throws Exception {
		Object[] r = check(Kind.PLAIN, AdTlsSettings.of(null, null, "127.0.0.1", null, null, null));

		assertEquals(AdService.AdCheck.CONNECTED, r[0]);
		assertTrue(((Seen) r[1]).bind);
		assertFalse(((Seen) r[1]).bindOverTls);
	}

	/**
	 * The TLS layer of the library (MINA of 2013) loses an answer now and then after a TLS 1.3 handshake (about every
	 * second connection, measured): the check then waits CHECK_TIMEOUT and fails. The test servers offer TLS 1.3, as
	 * Windows Server 2022 does.
	 */
	@Test
	void manyConnections_toServersThatOfferTls13_allSucceed() throws Exception {
		for (int i = 0; i < 8; i++) {
			assertEquals(AdService.AdCheck.CONNECTED, check(Kind.LDAPS, tls("ca.pem", HOST, true, false))[0], "ldaps " + i);
			assertEquals(AdService.AdCheck.CONNECTED, check(Kind.STARTTLS, tls("ca.pem", HOST, false, true))[0], "starttls " + i);
			assertEquals(AdService.AdCheck.CONNECTED,
					check(Kind.LDAPS, AdTlsSettings.of(null, "x", "127.0.0.1", true, false, true))[0], "trust all " + i);
		}
	}

	@Test
	void trustingAnyCertificate_bindsOverTls_asBefore() throws Exception {
		Object[] r = check(Kind.LDAPS, AdTlsSettings.of(null, "baska.example", "127.0.0.1", true, false, true));

		assertEquals(AdService.AdCheck.CONNECTED, r[0]);
		assertTrue(((Seen) r[1]).bindOverTls);
	}
}
