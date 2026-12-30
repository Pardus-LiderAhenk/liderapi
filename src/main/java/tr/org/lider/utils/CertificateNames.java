package tr.org.lider.utils;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Whether a server certificate is for a name: the name must be a DNS name or address in the subjectAltName of the
 * certificate (the subject is not looked at); a wildcard covers one label. Used for the XMPP server and for Active
 * Directory.
 */
public final class CertificateNames {

	private static final int DNS = 2;
	private static final int ADDRESS = 7;
	private static final Pattern IPV4 = Pattern.compile("(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}");
	private static final Pattern IPV6 = Pattern.compile("[0-9a-f.]*:[0-9a-f:.]*");

	private CertificateNames() {
	}

	public static boolean names(X509Certificate certificate, String name) {
		String wanted = normalize(name);
		if (wanted.isEmpty()) {
			return false;
		}
		boolean address = IPV4.matcher(wanted).matches() || IPV6.matcher(wanted).matches();
		try {
			Collection<List<?>> alternatives = certificate.getSubjectAlternativeNames();
			if (alternatives == null) {
				return false;
			}
			for (List<?> alternative : alternatives) {
				int type = (Integer) alternative.get(0);
				String value = String.valueOf(alternative.get(1));
				if (address ? type == ADDRESS && sameAddress(wanted, value)
						: type == DNS && dnsMatches(wanted, normalize(value))) {
					return true;
				}
			}
		} catch (CertificateException e) {
			return false;
		}
		return false;
	}

	private static String normalize(String name) {
		String result = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
		return result.endsWith(".") ? result.substring(0, result.length() - 1) : result;
	}

	/** Both are address literals: nothing is looked up. */
	private static boolean sameAddress(String wanted, String value) {
		try {
			return Arrays.equals(InetAddress.getByName(wanted).getAddress(), InetAddress.getByName(value).getAddress());
		} catch (UnknownHostException e) {
			return false;
		}
	}

	private static boolean dnsMatches(String wanted, String pattern) {
		if (!pattern.startsWith("*.")) {
			return pattern.equals(wanted);
		}
		String parent = pattern.substring(1);
		// *.kurum.example covers im.kurum.example, not kurum.example or a.im.kurum.example; never *.org
		return parent.indexOf('.', 1) > 0 && wanted.endsWith(parent)
				&& wanted.indexOf('.') == wanted.length() - parent.length() && wanted.indexOf('.') > 0;
	}
}
