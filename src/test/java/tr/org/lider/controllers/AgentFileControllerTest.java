package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import tr.org.lider.entities.TaskImpl;
import tr.org.lider.repositories.TaskRepository;
import tr.org.lider.security.AgentFileGrant;
import tr.org.lider.security.AgentFileGrant.Operation;
import tr.org.lider.security.AgentFileTokenService;
import tr.org.lider.services.AgentFileStore;

class AgentFileControllerTest {

	private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");
	private static final long MAX = 1024;

	@TempDir
	Path temp;

	private AgentFileTokenService tokens;
	private AgentFileStore store;
	private TaskRepository taskRepository;
	private AgentFileController controller;

	@BeforeEach
	void setUp() throws Exception {
		tokens = new AgentFileTokenService("Anahtar", "Jwt", Clock.fixed(NOW, ZoneOffset.UTC));
		store = new AgentFileStore(temp.resolve("files").toString());
		taskRepository = mock(TaskRepository.class);
		controller = new AgentFileController(tokens, store, taskRepository, MAX);
		lenient().when(taskRepository.findByTask(42L)).thenReturn(List.of(task(false, null)));
	}

	private static String md5(byte[] data) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(data));
	}

	private static TaskImpl task(boolean deleted, String remotePath) {
		TaskImpl task = new TaskImpl();
		task.setDeleted(deleted);
		task.setParameterMap(remotePath == null ? Map.of() : Map.of("remotePath", remotePath));
		return task;
	}

	private String token(Operation operation, long expiresAt) {
		return tokens.issue(new AgentFileGrant("ahenk-1", 42L, operation, expiresAt));
	}

	private static MockHttpServletRequest body(byte[] data) {
		MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/agent-file/x");
		request.setContent(data);
		return request;
	}

	private HttpStatus upload(String digest, String token, byte[] data) throws Exception {
		return HttpStatus.valueOf(controller.upload(digest, token, body(data)).getStatusCode().value());
	}

	@Test
	void upload_withUploadToken_keepsResultForThatAgent() throws Exception {
		byte[] data = "kurulu paketler".getBytes(StandardCharsets.UTF_8);

		assertEquals(HttpStatus.CREATED, upload(md5(data), token(Operation.UPLOAD, NOW.getEpochSecond() + 60), data));

		assertArrayEquals(data, store.takeResult("ahenk-1", md5(data)).orElseThrow());
	}

	@Test
	void upload_withoutValidToken_isForbidden() throws Exception {
		byte[] data = "x".getBytes(StandardCharsets.UTF_8);

		assertEquals(HttpStatus.FORBIDDEN, upload(md5(data), null, data));
		assertEquals(HttpStatus.FORBIDDEN, upload(md5(data), "bozuk.token", data));
		assertEquals(HttpStatus.FORBIDDEN, upload(md5(data), token(Operation.UPLOAD, NOW.getEpochSecond() - 1), data));
		assertFalse(store.takeResult("ahenk-1", md5(data)).isPresent());
	}

	@Test
	void upload_withDownloadToken_isForbidden() throws Exception {
		byte[] data = "x".getBytes(StandardCharsets.UTF_8);

		assertEquals(HttpStatus.FORBIDDEN, upload(md5(data), token(Operation.DOWNLOAD, NOW.getEpochSecond() + 60), data));
	}

	@Test
	void upload_ofScheduledTask_needsTheTaskToBeActive() throws Exception {
		byte[] data = "x".getBytes(StandardCharsets.UTF_8);
		String token = token(Operation.UPLOAD, 0);

		assertEquals(HttpStatus.CREATED, upload(md5(data), token, data));
		lenient().when(taskRepository.findByTask(42L)).thenReturn(List.of(task(true, null)));
		assertEquals(HttpStatus.FORBIDDEN, upload(md5(data), token, data));
		lenient().when(taskRepository.findByTask(42L)).thenReturn(List.of());
		assertEquals(HttpStatus.FORBIDDEN, upload(md5(data), token, data));
	}

	@Test
	void upload_whoseContentIsNotItsDigest_isBadRequest() throws Exception {
		byte[] data = "x".getBytes(StandardCharsets.UTF_8);

		assertEquals(HttpStatus.BAD_REQUEST,
				upload(md5("y".getBytes(StandardCharsets.UTF_8)), token(Operation.UPLOAD, 0), data));
	}

	@Test
	void upload_withMalformedDigest_isBadRequest() throws Exception {
		assertEquals(HttpStatus.BAD_REQUEST, upload("..%2F..%2Fetc", token(Operation.UPLOAD, 0), new byte[0]));
	}

	@Test
	void upload_largerThanMaximum_isTooLarge() throws Exception {
		byte[] data = new byte[(int) MAX + 1];

		assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, upload(md5(data), token(Operation.UPLOAD, 0), data));
		// as Tomcat gives the Content-Length header before the body is read
		MockHttpServletRequest declared = new MockHttpServletRequest("PUT", "/api/agent-file/x") {
			@Override
			public long getContentLengthLong() {
				return MAX + 1;
			}
		};
		declared.setContent(new byte[0]);
		assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, HttpStatus.valueOf(
				controller.upload(md5(new byte[0]), token(Operation.UPLOAD, 0), declared).getStatusCode().value()));
	}

	@Test
	void maximumSize_isFiftyMegabytesByDefault() {
		assertEquals(50L * 1024 * 1024, AgentFileController.DEFAULT_MAX_SIZE);
	}

	@Test
	void download_withDownloadToken_givesTheFileOfTheTask() throws Exception {
		byte[] data = "paylaşılan dosya".getBytes(StandardCharsets.UTF_8);
		String digest = store.saveShared(data);
		lenient().when(taskRepository.findByTask(42L))
				.thenReturn(List.of(task(false, "/home/test/agent-files/lider/" + digest)));

		ResponseEntity<Resource> response = controller.download(token(Operation.DOWNLOAD, NOW.getEpochSecond() + 60));

		assertEquals(HttpStatus.OK.value(), response.getStatusCode().value());
		assertArrayEquals(data, response.getBody().getContentAsByteArray());
	}

	@Test
	void download_withUploadToken_isForbidden() throws Exception {
		String digest = store.saveShared("x".getBytes(StandardCharsets.UTF_8));
		lenient().when(taskRepository.findByTask(42L)).thenReturn(List.of(task(false, "/agent-files/lider/" + digest)));

		assertEquals(HttpStatus.FORBIDDEN.value(), controller.download(token(Operation.UPLOAD, 0)).getStatusCode().value());
		assertEquals(HttpStatus.FORBIDDEN.value(), controller.download(null).getStatusCode().value());
	}

	@Test
	void download_ofCancelledScheduledTask_isForbidden() throws Exception {
		String digest = store.saveShared("x".getBytes(StandardCharsets.UTF_8));
		lenient().when(taskRepository.findByTask(42L)).thenReturn(List.of(task(true, "/agent-files/lider/" + digest)));

		assertEquals(HttpStatus.FORBIDDEN.value(), controller.download(token(Operation.DOWNLOAD, 0)).getStatusCode().value());
	}

	@Test
	void download_ofMissingFile_isNotFound() throws Exception {
		lenient().when(taskRepository.findByTask(42L))
				.thenReturn(List.of(task(false, "/agent-files/lider/" + md5(new byte[] { 7 }))));
		assertEquals(HttpStatus.NOT_FOUND.value(), controller.download(token(Operation.DOWNLOAD, 0)).getStatusCode().value());

		lenient().when(taskRepository.findByTask(42L)).thenReturn(List.of(task(false, "/etc/passwd")));
		assertEquals(HttpStatus.NOT_FOUND.value(), controller.download(token(Operation.DOWNLOAD, 0)).getStatusCode().value());
	}

	@Test
	void agentFileRequests_needNoLoginOfAConsoleUser() {
		assertTrue(List.of(tr.org.lider.security.WebSecurityConfig.PUBLIC_PATHS).contains("/api/agent-file/**"));
	}
}
