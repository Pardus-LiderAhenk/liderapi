package tr.org.lider.messaging.subscribers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class AgentPasswordStorageTest {

	private static final String RANDOM = UUID.randomUUID().toString();
	private static final String MADE_FROM_MAC = UUID.nameUUIDFromBytes("'08:00:27:aa:bb:cc'".getBytes()).toString();

	@Test
	void ldapKeepsASaltedDigest() throws Exception {
		String first = AgentPasswordStorage.ldapValue(RANDOM);
		String second = AgentPasswordStorage.ldapValue(RANDOM);

		assertTrue(SshaAssertions.isSshaOf(first, RANDOM));
		assertTrue(SshaAssertions.isSshaOf(second, RANDOM));
		assertNotEquals(first, second);
		assertFalse(first.contains(RANDOM));
		assertFalse(SshaAssertions.isSshaOf(first, MADE_FROM_MAC));
	}

	@Test
	void recordKeepsNoRandomPassword() {
		assertEquals("", AgentPasswordStorage.recordValue(RANDOM));
		assertEquals("", AgentPasswordStorage.recordValue("Zk3_q8-Vb1xYw0Tn5Rm2Lp7Hc4Jd6Fg9Se1Ua3Wo5Ki"));
		assertEquals("", AgentPasswordStorage.recordValue(null));
	}

	@Test
	void recordKeepsThePasswordMadeFromTheMac_soLiderCanCountIt() {
		// computable from the MAC addresses kept in the same record
		assertEquals(MADE_FROM_MAC, AgentPasswordStorage.recordValue(MADE_FROM_MAC));
		assertEquals(MADE_FROM_MAC.toUpperCase(), AgentPasswordStorage.recordValue(MADE_FROM_MAC.toUpperCase()));
	}
}
