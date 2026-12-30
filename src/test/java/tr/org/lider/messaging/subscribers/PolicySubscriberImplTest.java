package tr.org.lider.messaging.subscribers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.entities.AgentStatus;
import tr.org.lider.entities.CommandExecutionImpl;
import tr.org.lider.entities.CommandImpl;
import tr.org.lider.entities.PluginImpl;
import tr.org.lider.entities.PolicyImpl;
import tr.org.lider.entities.ProfileImpl;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.messaging.enums.DomainType;
import tr.org.lider.messaging.messages.ExecutePoliciesMessageImpl;
import tr.org.lider.messaging.messages.GetPoliciesMessageImpl;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.repositories.PolicyRepository;
import tr.org.lider.services.AdService;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.PolicyExceptionService;

@ExtendWith(MockitoExtension.class)
class PolicySubscriberImplTest {

    private static final String GROUP_DN = "cn=tarayici-deneme,ou=User,ou=Groups,dc=liderahenk,dc=org";

    @Mock
    private LDAPServiceImpl ldapService;
    @Mock
    private AdService adService;
    @Mock
    private ConfigurationService configurationService;
    @Mock
    private PolicyRepository policyDao;
    @Mock
    private PolicyExceptionService policyExceptionService;
    @Mock
    private AgentRepository agentRepository;

    @InjectMocks
    private PolicySubscriberImpl subscriber;

    @BeforeEach
    void setUp() {
        lenient().when(configurationService.getXmppServiceName()).thenReturn("im.liderahenk.org");
        lenient().when(configurationService.getDomainType()).thenReturn(DomainType.LDAP);
        lenient().when(configurationService.getLdapRootDn()).thenReturn("dc=liderahenk,dc=org");
    }

    private GetPoliciesMessageImpl request(String from) {
        GetPoliciesMessageImpl message = new GetPoliciesMessageImpl();
        message.setFrom(from);
        message.setUsername("test");
        return message;
    }

    private AgentImpl agent(AgentStatus status) {
        AgentImpl agent = new AgentImpl();
        agent.setJid("pc1");
        agent.setAgentStatus(status);
        return agent;
    }

    @Test
    void unregisteredSender_getsNothing() throws Exception {
        when(agentRepository.findByJid("8472613")).thenReturn(List.of());

        assertNull(subscriber.messageReceived(request("8472613@im.liderahenk.org/x")));

        verifyNoInteractions(policyDao, ldapService, adService, policyExceptionService);
    }

    @Test
    void otherDomain_getsNothing() throws Exception {
        assertNull(subscriber.messageReceived(request("pc1@baska.alan/Smack")));

        verifyNoInteractions(agentRepository, policyDao, ldapService, adService, policyExceptionService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "im.liderahenk.org", "@im.liderahenk.org/x", "pc1@" })
    void malformedSender_getsNothing(String from) throws Exception {
        assertNull(subscriber.messageReceived(request(from)));

        verifyNoInteractions(agentRepository, policyDao, ldapService, adService, policyExceptionService);
    }

    @Test
    void registeredAgent_withResourceAndUpperCaseDomain_getsPolicies() throws Exception {
        when(agentRepository.findByJid("pc1")).thenReturn(List.of(agent(AgentStatus.Active)));

        ExecutePoliciesMessageImpl response = subscriber.messageReceived(request("pc1@IM.liderahenk.org/ahenk"));

        assertNotNull(response);
        assertEquals("test", response.getUsername());
    }

    @Test
    void passiveAgent_stillGetsPolicies() throws Exception {
        when(agentRepository.findByJid("pc1")).thenReturn(List.of(agent(AgentStatus.Passive)));

        assertNotNull(subscriber.messageReceived(request("pc1@im.liderahenk.org")));
    }

    @Test
    void policyMessage_neverContainsFileServerConf() throws Exception {
        when(agentRepository.findByJid("pc1")).thenReturn(List.of(agent(AgentStatus.Active)));
        LdapEntry group = new LdapEntry();
        group.setDistinguishedName(GROUP_DN);
        when(ldapService.search(any(String.class), any(List.class), any(String[].class))).thenReturn(List.of(group));

        PluginImpl plugin = new PluginImpl();
        plugin.setUsesFileTransfer(true);
        ProfileImpl profile = new ProfileImpl();
        profile.setPlugin(plugin);
        PolicyImpl policy = new PolicyImpl();
        policy.setId(1L);
        policy.setPolicyVersion("1-1");
        policy.setProfiles(Set.of(profile));
        CommandExecutionImpl execution = new CommandExecutionImpl();
        execution.setId(7L);
        CommandImpl command = new CommandImpl();
        command.setCreateDate(new Date());
        when(policyDao.findPoliciesByGroupDn(GROUP_DN)).thenReturn(List.<Object[]>of(new Object[] { policy, execution, command }));

        ExecutePoliciesMessageImpl response = subscriber.messageReceived(request("pc1@im.liderahenk.org/ahenk"));

        assertEquals(1, response.getExecutePolicyList().size());
        assertNull(response.getExecutePolicyList().get(0).getFileServerConf());
        verify(configurationService, never()).getFileServerConf(anyString());
    }
}
