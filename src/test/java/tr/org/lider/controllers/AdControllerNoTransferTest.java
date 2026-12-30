package tr.org.lider.controllers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Accounts copied from Active Directory got their user name as the password: Lider no longer copies users or
 * groups from Active Directory to LDAP.
 */
class AdControllerNoTransferTest {

	@ParameterizedTest
	@ValueSource(strings = { "sync-user-from-ad-to-ldap", "sync-group-from-ad-to-ldap", "move-ad-user-to-ldap" })
	void transferFromAdToLdap_isGone(String path) throws Exception {
		MockMvcBuilders.standaloneSetup(new AdController()).build()
				.perform(post("/api/ad/" + path).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isNotFound());
	}
}
