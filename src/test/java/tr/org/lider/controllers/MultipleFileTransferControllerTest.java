package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import jakarta.servlet.http.HttpServletRequest;
import tr.org.lider.constant.RoleConstants;
import tr.org.lider.entities.PluginTask;
import tr.org.lider.models.ConfigParams;
import tr.org.lider.repositories.PluginTaskRepository;
import tr.org.lider.services.AgentFileStore;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.TaskService;
import tr.org.lider.utils.IRestResponse;

@ExtendWith(MockitoExtension.class)
class MultipleFileTransferControllerTest {

	private static final byte[] FILE = "paylasilan dosya".getBytes();
	private static final String DIGEST = "0123456789abcdef0123456789abcdef";
	private static final String DEST = "/agent-files/lider/";

	@Mock
	private TaskService taskService;
	@Mock
	private ConfigurationService configurationService;
	@Mock
	private PluginTaskRepository pluginTaskRepository;
	@Mock
	private AgentFileStore agentFileStore;
	@Spy
	@InjectMocks
	private MultipleFileTransferController controller;

	private ConfigParams params;

	@BeforeEach
	void setUp() {
		PluginTask stored = new PluginTask();
		stored.setRole(RoleConstants.ROLE_FILE_TRANSFER);
		when(pluginTaskRepository.findByCommandId("MULTIPLE-FILE-TRANSFER")).thenReturn(List.of(stored));
		params = mock(ConfigParams.class);
		when(params.getFileServerAgentFilePath()).thenReturn("/agent-files/{0}/");
		when(configurationService.getConfigParams()).thenReturn(params);
		lenient().when(taskService.execute(any())).thenReturn(mock(IRestResponse.class));
	}

	private PluginTask request() {
		PluginTask request = new PluginTask();
		request.setCommandId("MULTIPLE-FILE-TRANSFER");
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("encodedFile", Base64.getEncoder().encodeToString(FILE));
		parameters.put("fileName", "belge.txt");
		request.setParameterMap(parameters);
		return request;
	}

	private ResponseEntity<IRestResponse> execute(PluginTask request) throws Exception {
		return controller.executeTask(request, mock(HttpServletRequest.class));
	}

	private void transfer(String value) {
		ReflectionTestUtils.setField(controller, "transfer", value);
	}

	@Test
	void sshTransfer_sendsTheFileOnlyToTheFileServer() throws Exception {
		transfer("ssh");
		doReturn(DEST + DIGEST).when(controller).sendToFileServer(any(), any(), anyString());
		PluginTask request = request();

		assertEquals(HttpStatus.OK, execute(request).getStatusCode());

		verify(controller).sendToFileServer(params, FILE, DEST);
		verify(agentFileStore, never()).saveShared(any());
		assertEquals(DEST + DIGEST, request.getParameterMap().get("remotePath"));
		assertFalse(request.getParameterMap().containsKey("encodedFile"));
		verify(taskService).execute(request);
	}

	@Test
	void sshTransfer_whenTheFileServerFails_doesNotSendTheTask() throws Exception {
		transfer("ssh");
		doThrow(new IOException("kapali")).when(controller).sendToFileServer(any(), any(), anyString());

		assertEquals(HttpStatus.EXPECTATION_FAILED, execute(request()).getStatusCode());

		verify(taskService, never()).execute(any());
	}

	@Test
	void liderTransfer_keepsTheFile_andSendsItToTheFileServerForOlderAgents() throws Exception {
		transfer("lider");
		when(agentFileStore.saveShared(FILE)).thenReturn(DIGEST);
		doReturn(DEST + DIGEST).when(controller).sendToFileServer(any(), any(), anyString());
		PluginTask request = request();

		assertEquals(HttpStatus.OK, execute(request).getStatusCode());

		verify(agentFileStore).saveShared(FILE);
		verify(controller).sendToFileServer(params, FILE, DEST);
		assertEquals(DEST + DIGEST, request.getParameterMap().get("remotePath"));
		assertFalse(request.getParameterMap().containsKey("encodedFile"));
		verify(taskService).execute(request);
	}

	@Test
	void liderTransfer_whenTheFileServerFails_stillSendsTheTask() throws Exception {
		transfer("LIDER");
		when(agentFileStore.saveShared(FILE)).thenReturn(DIGEST);
		doThrow(new IOException("kapali")).when(controller).sendToFileServer(any(), any(), anyString());
		PluginTask request = request();

		assertEquals(HttpStatus.OK, execute(request).getStatusCode());

		assertEquals(DEST + DIGEST, request.getParameterMap().get("remotePath"));
		verify(taskService).execute(request);
	}

	@Test
	void liderTransfer_pathWithoutSlash_getsOne() throws Exception {
		transfer("lider");
		when(params.getFileServerAgentFilePath()).thenReturn("/agent-files/{0}");
		when(agentFileStore.saveShared(FILE)).thenReturn(DIGEST);
		doThrow(new IOException("kapali")).when(controller).sendToFileServer(any(), any(), anyString());
		PluginTask request = request();

		execute(request);

		assertEquals(DEST + DIGEST, request.getParameterMap().get("remotePath"));
	}

	@Test
	void liderTransfer_whenLiderCannotKeepTheFile_doesNotSendTheTask() throws Exception {
		transfer("lider");
		when(agentFileStore.saveShared(FILE)).thenThrow(new IOException("disk dolu"));

		assertEquals(HttpStatus.EXPECTATION_FAILED, execute(request()).getStatusCode());

		verify(controller, never()).sendToFileServer(any(), any(), anyString());
		verify(taskService, never()).execute(any());
	}
}
