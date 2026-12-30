package tr.org.lider.services;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import tr.org.lider.entities.PluginTask;

/**
 * Checks task parameters before a task is saved and sent.
 *
 * Agents up to 2.0.4 place these values into shell commands that run as root, so this
 * check also protects clients which are not updated yet.
 */
@Component
public class TaskParameterValidator {

	// NetBIOS names with underscore are accepted
	private static final String HOST_LABEL = "[A-Za-z0-9_](?:[A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?";
	private static final Pattern HOSTNAME = Pattern.compile(HOST_LABEL + "(?:\\." + HOST_LABEL + ")*");
	private static final Pattern HOSTNAME_LIST = Pattern.compile(HOSTNAME.pattern() + "(?:[ \\t]+" + HOSTNAME.pattern() + ")*");
	private static final Set<String> NETWORK_TYPES = Set.of("STATIC", "DHCP", "LOOPBACK");
	// the kernel accepts 15 characters
	private static final Pattern INTERFACE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,14}");
	private static final Pattern PREFIX_LENGTH = Pattern.compile("[0-9]|[12][0-9]|3[0-2]");
	private static final Pattern IPV4 = Pattern.compile("(?:(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(?:\\.(?!$)|$)){4}");
	private static final Pattern IPV6_CHARACTERS = Pattern.compile("(?=.*:)[0-9A-Fa-f:.]{2,45}");
	private static final Pattern DIRECTORY_USERNAME = Pattern.compile("[\\p{L}\\p{N}_][\\p{L}\\p{N}._@\\\\-]{0,255}");
	private static final Pattern PORT_SUFFIX = Pattern.compile(":\\d{1,5}$");
	private static final Pattern TRAILING_COMMAS = Pattern.compile("[, ]+$");
	private static final Pattern CONTROL_CHARACTER = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}]");
	private static final Pattern PACKAGE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9+._-]*(:[a-z0-9]+)?");

	/**
	 * Validates the parameters of the task and replaces the ones that must be sent in a different form.
	 * Commands which have no rule are not touched.
	 *
	 * @throws InvalidTaskParameterException if the task must not be sent
	 */
	public void validateAndNormalize(PluginTask task) throws InvalidTaskParameterException {
		if (task.getCommandId() == null) {
			return;
		}
		// Agents convert the command id to lower case and the database compares it case insensitively,
		// an exact comparison could be bypassed with "check_package"
		switch (task.getCommandId().toLowerCase(Locale.ROOT)) {
		case "check_package":
			validatePackageName(task);
			break;
		case "execute_xmessage":
			replace(task, "message", escapeForLegacyShell(getText(task, "message", "Mesaj içeriği geçersiz.")));
			break;
		case "execute_ad_login":
			validateAdLogin(task);
			break;
		case "execute_ldap_login":
			validateLdapLogin(task);
			break;
		case "add_network":
			validateNetwork(task);
			break;
		case "add_dns":
			checkAndTrim(task, "ip", TaskParameterValidator::isIpAddress, "IP adresi geçersiz.");
			break;
		case "add_domain":
			checkAndTrim(task, "domain", TaskParameterValidator::isHostnameList, "Etki alanı adı geçersiz.");
			break;
		case "add_host":
			checkAndTrim(task, "ip", TaskParameterValidator::isIpAddress, "IP adresi geçersiz.");
			checkAndTrim(task, "hostname", TaskParameterValidator::isHostnameList, "Makine adı geçersiz.");
			break;
		case "delete_network":
		case "delete_dns":
		case "delete_domain":
		case "delete_host":
			rejectLineBreaks(task);
			break;
		default:
			break;
		}
	}

	private void validateAdLogin(PluginTask task) {
		checkAndTrim(task, "domain_name", TaskParameterValidator::isHostname, "Etki alanı adı geçersiz.");

		// more than one server can be given with commas
		String error = "Active Directory sunucu adı geçersiz.";
		replace(task, "hostname", checkList(getText(task, "hostname", error), TaskParameterValidator::isHostname, error));
		error = "IP adresi geçersiz.";
		replace(task, "ip_address", checkList(getText(task, "ip_address", error), TaskParameterValidator::isIpAddress, error));

		checkAndTrim(task, "ad_username", value -> DIRECTORY_USERNAME.matcher(value).matches(),
				"Active Directory kullanıcı adı geçersiz.");
	}

	/** These values are written to /etc/network/interfaces, where a line can also be a command */
	private void validateNetwork(PluginTask task) {
		String error = "Ağ arayüzü türü geçersiz.";
		String type = check(getText(task, "type", error), NETWORK_TYPES::contains, error);
		checkAndTrim(task, "name", value -> INTERFACE_NAME.matcher(value).matches(), "Ağ arayüzü adı geçersiz.");
		if ("STATIC".equals(type)) {
			checkAndTrim(task, "ip", TaskParameterValidator::isIpv4, "IP adresi geçersiz.");
			checkAndTrim(task, "netmask", TaskParameterValidator::isNetmask, "Ağ maskesi geçersiz.");
			checkAndTrim(task, "gateway", TaskParameterValidator::isIpv4, "Ağ geçidi geçersiz.");
		} else {
			checkOptional(task, "ip", "IP adresi geçersiz.");
			checkOptional(task, "netmask", "Ağ maskesi geçersiz.");
			checkOptional(task, "gateway", "Ağ geçidi geçersiz.");
		}
	}

	/** Records written before the validation can have any text, they must still be deletable */
	private static void rejectLineBreaks(PluginTask task) {
		if (task.getParameterMap() == null) {
			return;
		}
		for (Object value : task.getParameterMap().values()) {
			if (value instanceof String && hasControlCharacter(((String) value).replace('\t', ' '))) {
				throw new InvalidTaskParameterException("Görev parametresi geçersiz karakter içeriyor.");
			}
		}
	}

	private static void checkAndTrim(PluginTask task, String key, Predicate<String> rule, String error) {
		replace(task, key, check(getText(task, key, error).strip(), rule, error));
	}

	/** These values are written to sssd.conf line by line */
	private void validateLdapLogin(PluginTask task) {
		// typed by the administrator on the settings page
		checkAndTrim(task, "server-address", value -> {
			String host = PORT_SUFFIX.matcher(value).replaceFirst("");
			return isHostname(host) || isIpAddress(value);
		}, "LDAP sunucu adresi geçersiz.");

		String error = "LDAP DN değeri geçersiz.";
		check(getText(task, "dn", error), value -> !value.isBlank() && !hasControlCharacter(value), error);
		checkOptional(task, "admin-dn", error);
		checkOptional(task, "admin-password", "LDAP parolası geçersiz.");
	}

	/** The agent uses its own value if the parameter is null */
	private static void checkOptional(PluginTask task, String key, String error) {
		if (task.getParameterMap().get(key) != null) {
			check(getText(task, key, error), value -> !hasControlCharacter(value), error);
		}
	}

	private static String check(String value, Predicate<String> rule, String error) {
		if (!rule.test(value)) {
			throw new InvalidTaskParameterException(error);
		}
		return value;
	}

	private static String checkList(String values, Predicate<String> rule, String error) {
		check(values, value -> !hasControlCharacter(value), error);
		String[] items = TRAILING_COMMAS.matcher(values).replaceFirst("").split(",");
		for (int i = 0; i < items.length; i++) {
			items[i] = check(items[i].strip(), rule, error);
		}
		return String.join(",", items);
	}

	static boolean hasControlCharacter(String value) {
		return CONTROL_CHARACTER.matcher(value).find();
	}

	static boolean isHostname(String value) {
		return value.length() <= 253 && HOSTNAME.matcher(value).matches();
	}

	/** Names separated by spaces, as in /etc/hosts and /etc/resolv.conf */
	static boolean isHostnameList(String value) {
		return HOSTNAME_LIST.matcher(value).matches();
	}

	static boolean isIpv4(String value) {
		return IPV4.matcher(value).matches();
	}

	/** Both 255.255.255.0 and 24 are accepted */
	static boolean isNetmask(String value) {
		if (PREFIX_LENGTH.matcher(value).matches()) {
			return true;
		}
		if (!isIpv4(value)) {
			return false;
		}
		long mask = 0;
		for (String part : value.split("\\.")) {
			mask = mask << 8 | Integer.parseInt(part);
		}
		// the bits after the first zero must be zero
		long hostBits = mask ^ 0xFFFFFFFFL;
		return (hostBits & (hostBits + 1)) == 0;
	}

	static boolean isIpAddress(String value) {
		if (isIpv4(value)) {
			return true;
		}
		if (!IPV6_CHARACTERS.matcher(value).matches()) {
			return false;
		}
		try {
			// a value with ":" is never looked up in DNS
			InetAddress.getByName(value);
			return true;
		} catch (UnknownHostException e) {
			return false;
		}
	}

	private void validatePackageName(PluginTask task) {
		String error = "Paket adı geçersiz karakter içeriyor.";
		String packageName = getText(task, "packageName", error).trim();
		if (!PACKAGE_NAME.matcher(packageName).matches()) {
			throw new InvalidTaskParameterException(error);
		}
		replace(task, "packageName", packageName);
	}

	/**
	 * Agents up to 2.0.4 run <code>su user -c "... --text '{message}'"</code>. The text is read by two shells:
	 * the outer one expands $, ` and \ inside double quotes, the inner one ends the text at a single quote.
	 * Newer agents do not use a shell and reverse this escaping.
	 */
	static String escapeForLegacyShell(String message) {
		// the console escapes quotes on its own, restore the original text first
		String text = message.replace("\"\\\"\"", "\"").replace("'\\''", "'");
		return text.replace("'", "'\\''").replaceAll("[\\\\$`\"]", "\\\\$0");
	}

	private static String getText(PluginTask task, String key, String error) {
		Object value = task.getParameterMap() == null ? null : task.getParameterMap().get(key);
		// a list or an object would reach the command of the agent without being checked
		if (!(value instanceof String)) {
			throw new InvalidTaskParameterException(error);
		}
		return (String) value;
	}

	private static void replace(PluginTask task, String key, Object value) {
		Map<String, Object> parameterMap = new LinkedHashMap<>(task.getParameterMap());
		parameterMap.put(key, value);
		task.setParameterMap(parameterMap);
	}
}
