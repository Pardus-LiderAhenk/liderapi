package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.apache.directory.api.ldap.model.entry.DefaultEntry;
import org.apache.directory.api.ldap.model.entry.Entry;
import org.apache.directory.api.ldap.model.exception.LdapException;
import org.apache.directory.api.ldap.model.message.ModifyRequest;
import org.apache.directory.api.ldap.model.message.ModifyResponse;
import org.apache.directory.api.ldap.model.message.ModifyResponseImpl;
import org.apache.directory.api.ldap.model.message.ResultCodeEnum;
import org.apache.directory.ldap.client.api.LdapConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.ldap.LDAPServiceImpl;

@ExtendWith(MockitoExtension.class)
class LdapAclHardeningServiceTest {

    private static final String CONFIG_DN = "olcDatabase={1}mdb,cn=config";

    @Mock
    private LDAPServiceImpl ldapService;

    @Mock
    private ConfigurationService configurationService;

    @Mock
    private LdapConnection connection;

    @InjectMocks
    private LdapAclHardeningService service;

    @BeforeEach
    void setUp() {
        lenient().when(configurationService.getUserGroupLdapBaseDn()).thenReturn("ou=User,ou=Groups,dc=liderahenk,dc=org");
    }

    private void serverHas(String... olcAccess) throws Exception {
        Entry entry = new DefaultEntry(CONFIG_DN);
        entry.add("olcAccess", olcAccess);
        when(ldapService.openConfigConnection()).thenReturn(connection);
        when(connection.lookup(CONFIG_DN, "olcAccess")).thenReturn(entry);
    }

    private static ModifyResponse response(ResultCodeEnum code) {
        ModifyResponse response = new ModifyResponseImpl();
        response.getLdapResult().setResultCode(code);
        return response;
    }

    @Test
    void vulnerableRule_isReplacedInOneRequest() throws Exception {
        serverHas("{0}to attrs=userPassword by self write by anonymous auth by * none", "{1}to * by self write");
        when(connection.modify(any(ModifyRequest.class))).thenReturn(response(ResultCodeEnum.SUCCESS));

        assertEquals(4, service.harden());

        ArgumentCaptor<ModifyRequest> request = ArgumentCaptor.forClass(ModifyRequest.class);
        verify(connection).modify(request.capture());
        assertEquals(CONFIG_DN, request.getValue().getName().getName());
        assertEquals(4, request.getValue().getModifications().size());
        verify(connection).close();
    }

    @Test
    void hardenedRules_sendNothing() throws Exception {
        serverHas("{0}to attrs=userPassword by self write by anonymous auth by * none",
                "{1}to attrs=cn,sn,telephoneNumber,mail,homePostalAddress,preferredLanguage by self write", "{2}to * by self read");

        assertEquals(0, service.harden());

        verify(connection, never()).modify(any(ModifyRequest.class));
        verify(connection).close();
    }

    @Test
    void unreachableLdap_doesNotStopStartup() throws Exception {
        when(ldapService.openConfigConnection()).thenThrow(new LdapException("Connection refused"));

        assertEquals(-1, service.harden());
    }

    @Test
    void rejectedChange_isReported() throws Exception {
        serverHas("{0}to * by self write");
        when(connection.modify(any(ModifyRequest.class))).thenReturn(response(ResultCodeEnum.INSUFFICIENT_ACCESS_RIGHTS));

        assertEquals(-1, service.harden());

        verify(connection).close();
    }

    @Test
    void missingConfigEntry_sendsNothing() throws Exception {
        when(ldapService.openConfigConnection()).thenReturn(connection);
        when(connection.lookup(CONFIG_DN, "olcAccess")).thenReturn(null);

        assertEquals(0, service.harden());

        verify(connection, never()).modify(any(ModifyRequest.class));
    }
}
