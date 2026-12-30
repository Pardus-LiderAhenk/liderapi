package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.apache.directory.api.ldap.model.message.SearchScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import tr.org.lider.constant.RoleConstants;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.repositories.AgentUserSessionRepository;
import tr.org.lider.security.User;

/** Console accounts are taken only from the user folder, not from every folder of the directory */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

	private static final String USERS = "ou=Users,dc=liderahenk,dc=org";

	@Mock
	private LDAPServiceImpl ldapService;
	@Mock
	private ConfigurationService configurationService;
	@Mock
	private AgentUserSessionRepository agentUserSessionRepository;

	@InjectMocks
	private UserService userService;

	private static LdapEntry account(String dn, String role) {
		LdapEntry entry = new LdapEntry();
		entry.setDistinguishedName(dn);
		entry.setAttributesMultiValues(Map.of("liderPrivilege", new String[] { RoleConstants.ROLE_USER, role }));
		return entry;
	}

	@BeforeEach
	void plantedAccount() throws Exception {
		when(configurationService.getUserLdapBaseDn()).thenReturn(USERS);
		// what a search of the whole directory would find
		lenient().when(ldapService.findSubEntries(anyString(), any(String[].class), any())).thenReturn(
				List.of(account("uid=ali,ou=Lab,ou=Agents,dc=liderahenk,dc=org", RoleConstants.ROLE_ADMIN)));
	}

	@Test
	void accountInAnotherFolder_canNotLogIn() throws Exception {
		when(ldapService.findSubEntries(eq(USERS), contains("(uid=ali)"), any(String[].class), eq(SearchScope.SUBTREE)))
				.thenReturn(List.of());

		assertThrows(UsernameNotFoundException.class, () -> userService.loadUserByUsername("ali"));
	}

	@Test
	void accountInTheUserFolder_isTakenInsteadOfAnotherWithTheSameName() throws Exception {
		when(ldapService.findSubEntries(eq(USERS), contains("(uid=ali)"), any(String[].class), eq(SearchScope.SUBTREE)))
				.thenReturn(List.of(account("uid=ali," + USERS, RoleConstants.ROLE_COMPUTERS)));

		User user = userService.loadUserByUsername("ali");

		assertEquals("uid=ali," + USERS, user.getDn());
		assertEquals(List.of(RoleConstants.ROLE_USER, RoleConstants.ROLE_COMPUTERS), user.getRoles());
		verify(ldapService, never()).findSubEntries(anyString(), any(String[].class), any());
	}
}
