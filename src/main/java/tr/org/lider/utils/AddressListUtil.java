package tr.org.lider.utils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reduces the comma separated MAC / IP address lists an agent reports in its REGISTER message so
 * that they fit the database column.
 *
 * <p>{@code c_agent.mac_addresses} and {@code c_agent.ip_addresses} are {@code varchar(255)}. A client
 * that runs Docker reports every {@code docker0} / {@code br-*} / {@code veth*} interface: 14 interfaces
 * produce a 292 character string and the insert fails with
 * "Data truncation: Data too long for column 'mac_addresses'", so registration never completes.</p>
 *
 * <p>Widening the column through the JPA annotation is not enough on existing installations, because the
 * schema is managed with {@code spring.jpa.hibernate.ddl-auto=update} and Hibernate's schema update does
 * not change the type or length of an existing column. The guard therefore lives on the data side.</p>
 *
 * <p>Behaviour: entries are trimmed, duplicates (compared without quotes, case insensitively) and empty
 * entries are dropped, and if the result still exceeds the limit, trailing <b>whole entries</b> are
 * dropped - the string is never cut in the middle of an address. Each entry keeps its original spelling
 * (including the single quotes the agent uses), so existing comparison and display code is unaffected.</p>
 */
public final class AddressListUtil {

	/** Width of the {@code c_agent.mac_addresses} / {@code ip_addresses} columns. */
	public static final int COLUMN_LENGTH = 255;

	private AddressListUtil() {
	}

	public static String normalize(String list) {
		return normalize(list, COLUMN_LENGTH);
	}

	public static String normalize(String list, int maxLength) {
		if (list == null) {
			return null;
		}
		Set<String> seen = new LinkedHashSet<String>();
		List<String> entries = new ArrayList<String>();
		for (String raw : list.split(",")) {
			String entry = raw.trim();
			if (entry.isEmpty()) {
				continue;
			}
			String key = entry.replace("'", "").replace("\"", "").trim().toLowerCase();
			if (key.isEmpty() || !seen.add(key)) {
				continue;
			}
			entries.add(entry);
		}
		StringBuilder sb = new StringBuilder();
		int dropped = 0;
		for (String entry : entries) {
			int extra = (sb.length() == 0 ? 0 : 1) + entry.length();
			if (sb.length() + extra > maxLength) {
				dropped++;
				continue;
			}
			if (sb.length() > 0) {
				sb.append(',');
			}
			sb.append(entry);
		}
		if (dropped > 0 && sb.length() == 0 && !entries.isEmpty()) {
			// A single entry longer than the column (malformed input): last resort, cut it.
			String first = entries.get(0);
			return first.substring(0, Math.min(first.length(), maxLength));
		}
		return sb.toString();
	}

	/** Number of entries that did not fit (for logging). */
	public static int droppedEntryCount(String list) {
		if (list == null) {
			return 0;
		}
		return entryCount(list) - entryCount(normalize(list));
	}

	private static int entryCount(String list) {
		int n = 0;
		for (String raw : list.split(",")) {
			if (!raw.trim().isEmpty()) {
				n++;
			}
		}
		return n;
	}
}
