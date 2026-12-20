package tr.org.lider.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import tr.org.lider.messaging.messages.RegistrationMessageImpl;

/** A MAC/IP list overflow must not turn into an endless registration loop. */
class AddressListUtilTest {

	/** The real input from the bug report: 14 interfaces on a client running Docker. */
	private static String fourteenInterfaces() {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 14; i++) {
			if (i > 0) {
				sb.append(',');
			}
			sb.append(String.format("'02:42:ac:%02x:%02x:%02x'", i, i, i));
		}
		return sb.toString();
	}

	@Test
	@DisplayName("null and empty input pass through")
	void nullAndEmpty() {
		assertNull(AddressListUtil.normalize(null));
		assertEquals("", AddressListUtil.normalize(""));
	}

	@Test
	@DisplayName("a normal list is unchanged")
	void normalListUnchanged() {
		String list = "'00:11:22:33:44:55','66:77:88:99:aa:bb'";
		assertEquals(list, AddressListUtil.normalize(list));
	}

	@Test
	@DisplayName("a 14-interface string (292 chars) fits the column and is never cut mid-entry")
	void overflowIsFitted() {
		String raw = fourteenInterfaces();
		assertTrue(raw.length() > AddressListUtil.COLUMN_LENGTH, "sample input must overflow: " + raw.length());
		String result = AddressListUtil.normalize(raw);
		assertTrue(result.length() <= AddressListUtil.COLUMN_LENGTH, "result is " + result.length() + " chars");
		for (String entry : result.split(",")) {
			assertTrue(entry.matches("'[0-9a-f:]{17}'"), "truncated MAC: " + entry);
		}
		assertTrue(AddressListUtil.droppedEntryCount(raw) > 0);
	}

	@Test
	@DisplayName("duplicate addresses are dropped, order is preserved")
	void duplicatesDropped() {
		assertEquals("'00:11:22:33:44:55','AA:BB:CC:DD:EE:FF'",
				AddressListUtil.normalize("'00:11:22:33:44:55', '00:11:22:33:44:55' ,'AA:BB:CC:DD:EE:FF'"));
	}

	@Test
	@DisplayName("empty entries are dropped")
	void emptyEntriesDropped() {
		assertEquals("'00:11:22:33:44:55'", AddressListUtil.normalize(",'00:11:22:33:44:55', ,"));
	}

	@Test
	@DisplayName("the REGISTER message fits its MAC and IP fields to the column")
	void messageFieldsAreFitted() {
		RegistrationMessageImpl m = new RegistrationMessageImpl();
		m.setMacAddresses(fourteenInterfaces());
		m.setIpAddresses(fourteenInterfaces());
		assertTrue(m.getMacAddresses().length() <= AddressListUtil.COLUMN_LENGTH);
		assertTrue(m.getIpAddresses().length() <= AddressListUtil.COLUMN_LENGTH);
	}
}
