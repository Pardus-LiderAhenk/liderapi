package tr.org.lider.ldap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.directory.api.ldap.model.entry.DefaultEntry;
import org.apache.directory.api.ldap.model.entry.Entry;
import org.apache.directory.api.ldap.model.entry.Modification;
import org.apache.directory.api.ldap.model.entry.ModificationOperation;
import org.apache.directory.api.ldap.model.entry.Value;
import org.apache.directory.ldap.client.api.LdapConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Console users write their own entry with their own LDAP account. Sending every attribute
 * back made the server check write access on liderPrivilege and objectClass as well.
 */
class LDAPServiceImplUpdateEntryTest {

    private static final String DN = "cn=kisitli,ou=Users,dc=liderahenk,dc=org";

    private LDAPServiceImpl service;
    private LdapConnection connection;

    @BeforeEach
    void setUp() throws Exception {
        service = spy(new LDAPServiceImpl());
        connection = mock(LdapConnection.class);
        doReturn(connection).when(service).getConnection();
        doNothing().when(service).releaseConnection(any());

        Entry entry = new DefaultEntry(DN);
        entry.add("objectClass", "inetOrgPerson", "pardusLider");
        entry.add("cn", "kisitli", "Kisitli Kullanici");
        entry.add("sn", "kisitli");
        entry.add("liderPrivilege", "ROLE_USER", "ROLE_COMPUTERS");
        when(connection.lookup(DN)).thenReturn(entry);
    }

    private List<Modification> sentModifications() throws Exception {
        ArgumentCaptor<Modification> captor = ArgumentCaptor.forClass(Modification.class);
        verify(connection).modify(eq(DN), captor.capture());
        verify(connection, never()).modify(any(Entry.class), any(ModificationOperation.class));
        return captor.getAllValues();
    }

    private static List<String> values(Modification modification) {
        List<String> result = new ArrayList<>();
        for (Value<?> value : modification.getAttribute()) {
            result.add(value.getString());
        }
        return result;
    }

    @Test
    void onlyTheChangedAttributeIsSent() throws Exception {
        service.updateEntry(DN, "sn", "Kisitli Deneme");

        List<Modification> modifications = sentModifications();
        assertEquals(1, modifications.size());
        assertEquals(ModificationOperation.REPLACE_ATTRIBUTE, modifications.get(0).getOperation());
        assertEquals("sn", modifications.get(0).getAttribute().getUpId());
        assertEquals(Arrays.asList("Kisitli Deneme"), values(modifications.get(0)));
    }

    @Test
    void firstValueOfAMultiValuedAttributeIsReplacedAsBefore() throws Exception {
        service.updateEntry(DN, "cn", "Yeni Ad");

        List<Modification> modifications = sentModifications();
        assertEquals(1, modifications.size());
        assertEquals(Arrays.asList("Kisitli Kullanici", "Yeni Ad"), values(modifications.get(0)));
    }

    @Test
    void missingAttributeIsAdded() throws Exception {
        service.updateEntry(DN, "telephoneNumber", "1234");

        List<Modification> modifications = sentModifications();
        assertEquals(1, modifications.size());
        assertEquals("telephoneNumber", modifications.get(0).getAttribute().getUpId());
        assertEquals(Arrays.asList("1234"), values(modifications.get(0)));
    }
}
