package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.entities.AgentStatus;
import tr.org.lider.entities.PluginImpl;
import tr.org.lider.entities.PluginTask;
import tr.org.lider.entities.TaskImpl;
import tr.org.lider.ldap.DNType;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.messaging.enums.Protocol;
import tr.org.lider.messaging.messages.ExecuteTaskMessageImpl;
import tr.org.lider.messaging.messages.FileServerConf;
import tr.org.lider.messaging.messages.ILiderMessage;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.repositories.TaskRepository;
import tr.org.lider.utils.IRestResponse;
import tr.org.lider.utils.ResponseFactoryService;
import tr.org.lider.utils.RestResponseStatus;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

    @Mock
    private TaskParameterValidator taskParameterValidator;
    @Mock
    private ResponseFactoryService responseFactoryService;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private IMessagingService messagingService;
    @Mock
    private LDAPServiceImpl ldapService;
    @Mock
    private CommandService commandService;
    @Mock
    private ConfigurationService configService;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private PluginTaskService pluginTaskService;
    @Mock
    private OperationLogService operationLogService;
    @Mock
    private FileServerConfProvider fileServerConfProvider;

    @InjectMocks
    private TaskService taskService;

    @Test
    void execute_invalidParameter_returnsErrorAndSendsNothing() {
        PluginTask request = new PluginTask();
        IRestResponse error = mock(IRestResponse.class);
        doThrow(new InvalidTaskParameterException("Paket adı geçersiz karakter içeriyor."))
                .when(taskParameterValidator).validateAndNormalize(any());
        when(responseFactoryService.createResponse(RestResponseStatus.ERROR, "Paket adı geçersiz karakter içeriyor."))
                .thenReturn(error);

        assertSame(error, taskService.execute(request));

        verifyNoInteractions(taskRepository, messagingService, ldapService, commandService);
    }

    @Test
    void execute_taskWithoutFile_ofFileTransferPlugin_sendsNoFileServerAccount() throws Exception {
        PluginTask request = requestFor("CHECK_PACKAGE", null);
        when(fileServerConfProvider.forTask(eq("CHECK_PACKAGE"), eq("ahenk-1"), eq(42L), eq(false))).thenReturn(null);

        assertNull(sentMessage(request).getFileServerConf());

        verify(configService, never()).getFileServerConf(anyString());
    }

    @Test
    void execute_sendsFileServerSettingsChosenForTheTask() throws Exception {
        PluginTask request = requestFor("INSTALLED_PACKAGES", "0 3 * * *");
        FileServerConf conf = new FileServerConf(new HashMap<>(), Protocol.SSH);
        when(fileServerConfProvider.forTask(eq("INSTALLED_PACKAGES"), eq("ahenk-1"), eq(42L), eq(true)))
                .thenReturn(conf);

        assertSame(conf, sentMessage(request).getFileServerConf());
    }

    /** Task for one active agent, of a plugin that uses file transfer. */
    private PluginTask requestFor(String commandId, String cronExpression) throws Exception {
        PluginImpl plugin = new PluginImpl();
        plugin.setUsesFileTransfer(true);
        LdapEntry agentEntry = new LdapEntry("cn=ahenk-1,ou=Ahenkler,dc=lab", Map.of("uid", "ahenk-1"),
                new HashMap<>(), null, DNType.AHENK);
        PluginTask request = new PluginTask();
        request.setPlugin(plugin);
        request.setCommandId(commandId);
        request.setCronExpression(cronExpression);
        request.setParameterMap(new HashMap<>());
        request.setEntryList(List.of(agentEntry));

        AgentImpl agent = new AgentImpl();
        agent.setAgentStatus(AgentStatus.Active);
        when(agentRepository.findByJid("ahenk-1")).thenReturn(List.of(agent));
        when(configService.getAgentLdapJidAttribute()).thenReturn("uid");
        when(ldapService.getEntry(eq(agentEntry.getDistinguishedName()), any())).thenReturn(agentEntry);
        when(ldapService.search(eq("uid"), eq("ahenk-1"), any())).thenReturn(List.of(agentEntry));
        when(ldapService.isAhenk(agentEntry)).thenReturn(true);
        when(taskRepository.save(any(TaskImpl.class))).thenAnswer(invocation -> {
            TaskImpl task = invocation.getArgument(0);
            task.setId(42L);
            return task;
        });
        return request;
    }

    private ExecuteTaskMessageImpl sentMessage(PluginTask request) throws Exception {
        taskService.execute(request);
        ArgumentCaptor<ILiderMessage> message = ArgumentCaptor.forClass(ILiderMessage.class);
        verify(messagingService).sendMessage(message.capture());
        return (ExecuteTaskMessageImpl) message.getValue();
    }
}
