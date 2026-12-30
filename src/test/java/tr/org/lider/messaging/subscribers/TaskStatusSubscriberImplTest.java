package tr.org.lider.messaging.subscribers;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.entities.CommandExecutionImpl;
import tr.org.lider.entities.CommandExecutionResultImpl;
import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.message.service.WsMessageSender;
import tr.org.lider.messaging.enums.ContentType;
import tr.org.lider.messaging.enums.StatusCode;
import tr.org.lider.messaging.messages.ITaskStatusMessage;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.repositories.CommandExecutionRepository;
import tr.org.lider.repositories.CommandExecutionResultRepository;
import tr.org.lider.services.AgentFileStore;
import tr.org.lider.services.ConfigurationService;

@ExtendWith(MockitoExtension.class)
class TaskStatusSubscriberImplTest {

    private static final String DIGEST = "d41d8cd98f00b204e9800998ecf8427e";

    @Mock
    private AgentRepository agentRepository;
    @Mock
    private CommandExecutionRepository commandExecutionRepository;
    @Mock
    private CommandExecutionResultRepository commandExecutionResultRepository;
    @Mock
    private ConfigurationService configurationService;
    @Mock
    private IMessagingService messagingService;
    @Mock
    private WsMessageSender messagingTemplate;
    @Mock
    private AgentFileStore agentFileStore;

    @Spy
    @InjectMocks
    private TaskStatusSubscriberImpl subscriber;

    private CommandExecutionImpl execution;

    @BeforeEach
    void setUp() {
        AgentImpl agent = mock(AgentImpl.class);
        execution = mock(CommandExecutionImpl.class);
        lenient().when(agentRepository.findByJid("pardus")).thenReturn(List.of(agent));
        lenient().when(commandExecutionRepository.findCommandExecutionByTaskAndUid("pardus", 5L)).thenReturn(List.of(execution));
        lenient().when(commandExecutionResultRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(configurationService.getFileServerAgentFilePath()).thenReturn("/agent-files/{0}/");
    }

    private ITaskStatusMessage fileResult(Object digest, boolean withDigest) {
        Map<String, Object> data = new HashMap<>();
        if (withDigest) {
            data.put("md5", digest);
        }
        ITaskStatusMessage message = mock(ITaskStatusMessage.class);
        when(message.getFrom()).thenReturn("pardus@liderahenk.org/receiver");
        when(message.getTaskId()).thenReturn(5L);
        when(message.getContentType()).thenReturn(ContentType.TEXT_PLAIN);
        lenient().when(message.getResponseData()).thenReturn(data);
        lenient().when(message.getResponseCode()).thenReturn(StatusCode.TASK_PROCESSING);
        return message;
    }

    private CommandExecutionResultImpl savedResult() {
        ArgumentCaptor<CommandExecutionResultImpl> captor = ArgumentCaptor.forClass(CommandExecutionResultImpl.class);
        verify(commandExecutionResultRepository).save(captor.capture());
        return captor.getValue();
    }

    @ParameterizedTest
    @ValueSource(strings = { "../../etc/passwd", DIGEST + "/../x", DIGEST + "\n", "/etc/hostname", "" })
    void traversalValue_isNotFetched(String digest) throws Exception {
        subscriber.messageReceived(fileResult(digest, true));

        verify(subscriber, never()).fetchAgentFile(anyString());
        assertNull(savedResult().getResponseData());
    }

    @Test
    void missingMd5_isHandled() throws Exception {
        subscriber.messageReceived(fileResult(null, false));

        verify(subscriber, never()).fetchAgentFile(anyString());
        assertNull(savedResult().getResponseData());
    }

    @Test
    void nonTextMd5_isNotFetched() throws Exception {
        subscriber.messageReceived(fileResult(12345, true));

        verify(subscriber, never()).fetchAgentFile(anyString());
        assertNull(savedResult().getResponseData());
    }

    @Test
    void validMd5_isFetched() throws Exception {
        doReturn("paket listesi".getBytes()).when(subscriber).fetchAgentFile(anyString());

        subscriber.messageReceived(fileResult(DIGEST, true));

        verify(subscriber).fetchAgentFile("/agent-files/pardus/" + DIGEST);
        assertArrayEquals("paket listesi".getBytes(), savedResult().getResponseData());
    }

    @Test
    void upperCaseMd5_isFetched() throws Exception {
        doReturn(new byte[] { 1 }).when(subscriber).fetchAgentFile(anyString());

        subscriber.messageReceived(fileResult(DIGEST.toUpperCase(), true));

        verify(subscriber).fetchAgentFile("/agent-files/pardus/" + DIGEST.toUpperCase());
    }

    @Test
    void missingFileOnServer_savesResultWithoutData() throws Exception {
        doReturn(null).when(subscriber).fetchAgentFile(anyString());

        subscriber.messageReceived(fileResult(DIGEST, true));

        assertNull(savedResult().getResponseData());
    }

    @Test
    void isValidMd5_acceptsOnlyDigests() {
        assertTrue(TaskStatusSubscriberImpl.isValidMd5(DIGEST));
        assertTrue(TaskStatusSubscriberImpl.isValidMd5(DIGEST.toUpperCase()));
        assertFalse(TaskStatusSubscriberImpl.isValidMd5(null));
        assertFalse(TaskStatusSubscriberImpl.isValidMd5(DIGEST + "0"));
        assertFalse(TaskStatusSubscriberImpl.isValidMd5(DIGEST.substring(1)));
        assertFalse(TaskStatusSubscriberImpl.isValidMd5("g" + DIGEST.substring(1)));
        assertFalse(TaskStatusSubscriberImpl.isValidMd5(DIGEST + "\n"));
    }

    @Test
    void resultKeptByLider_isTakenWithoutTheFileServer() throws Exception {
        when(agentFileStore.takeResult("pardus", DIGEST)).thenReturn(Optional.of("servis listesi".getBytes()));

        subscriber.messageReceived(fileResult(DIGEST, true));

        verify(subscriber, never()).fetchAgentFile(anyString());
        assertArrayEquals("servis listesi".getBytes(), savedResult().getResponseData());
    }

    @Test
    void resultNotKeptByLider_isCopiedFromTheFileServer() throws Exception {
        when(agentFileStore.takeResult("pardus", DIGEST)).thenReturn(Optional.empty());
        doReturn("paket listesi".getBytes()).when(subscriber).fetchAgentFile(anyString());

        subscriber.messageReceived(fileResult(DIGEST, true));

        verify(subscriber).fetchAgentFile("/agent-files/pardus/" + DIGEST);
        assertArrayEquals("paket listesi".getBytes(), savedResult().getResponseData());
    }

    @Test
    void digestLiderDoesNotKeep_isCopiedFromTheFileServer() throws Exception {
        when(agentFileStore.takeResult("pardus", DIGEST.toUpperCase())).thenThrow(new IllegalArgumentException());
        doReturn(new byte[] { 1 }).when(subscriber).fetchAgentFile(anyString());

        subscriber.messageReceived(fileResult(DIGEST.toUpperCase(), true));

        verify(subscriber).fetchAgentFile("/agent-files/pardus/" + DIGEST.toUpperCase());
    }
}
