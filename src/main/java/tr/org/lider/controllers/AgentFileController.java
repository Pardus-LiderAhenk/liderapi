package tr.org.lider.controllers;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import tr.org.lider.entities.TaskImpl;
import tr.org.lider.repositories.TaskRepository;
import tr.org.lider.security.AgentFileGrant;
import tr.org.lider.security.AgentFileGrant.Operation;
import tr.org.lider.security.AgentFileTokenService;
import tr.org.lider.services.AgentFileStore;

/**
 * Files agents copy with the file token of their task instead of the file
 * server account. No console login is needed: the token, sent in the
 * X-Lider-File-Token header so that it is in no URL or access log, is the
 * only authorization.
 */
@RestController
@RequestMapping("/api/agent-file")
public class AgentFileController {

	public static final String TOKEN_HEADER = "X-Lider-File-Token";
	static final long DEFAULT_MAX_SIZE = 50L * 1024 * 1024;

	private static final Logger logger = LoggerFactory.getLogger(AgentFileController.class);

	private final AgentFileTokenService tokens;
	private final AgentFileStore store;
	private final TaskRepository taskRepository;
	private final long maxSize;

	@Autowired
	public AgentFileController(AgentFileTokenService tokens, AgentFileStore store, TaskRepository taskRepository,
			@Value("${lider.agent-file.max-size:" + DEFAULT_MAX_SIZE + "}") long maxSize) {
		this.tokens = tokens;
		this.store = store;
		this.taskRepository = taskRepository;
		this.maxSize = maxSize;
	}

	/** A result the agent sends, named by the MD5 digest of its content. */
	@PutMapping("/{md5}")
	public ResponseEntity<Void> upload(@PathVariable("md5") String md5,
			@RequestHeader(value = TOKEN_HEADER, required = false) String token, HttpServletRequest request) {
		Optional<AgentFileGrant> grant = grantFor(token, Operation.UPLOAD);
		if (grant.isEmpty()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
		}
		if (!AgentFileStore.isDigest(md5)) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
		}
		if (request.getContentLengthLong() > maxSize) {
			return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
		}
		try {
			store.saveResult(grant.get().agentUid(), md5, request.getInputStream(), maxSize);
		} catch (AgentFileStore.TooLargeException e) {
			return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
		} catch (AgentFileStore.ChecksumMismatchException e) {
			logger.warn("File of agent {} for task {} is refused: {}", grant.get().agentUid(), grant.get().taskId(),
					e.getMessage());
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
		} catch (IOException e) {
			logger.error("File of agent {} for task {} could not be kept: {}", grant.get().agentUid(),
					grant.get().taskId(), e.getMessage());
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
		}
		return ResponseEntity.status(HttpStatus.CREATED).build();
	}

	/** The file the task of the token gives to the agent. */
	@GetMapping
	public ResponseEntity<Resource> download(@RequestHeader(value = TOKEN_HEADER, required = false) String token) {
		Optional<AgentFileGrant> grant = grantFor(token, Operation.DOWNLOAD);
		if (grant.isEmpty()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
		}
		Optional<Path> file = task(grant.get().taskId()).map(TaskImpl::getParameterMap)
				.map(parameters -> parameters.get("remotePath")).filter(String.class::isInstance)
				.map(remotePath -> Paths.get((String) remotePath).getFileName())
				.map(Path::toString).filter(AgentFileStore::isDigest).flatMap(store::shared);
		if (file.isEmpty()) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
		}
		return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
				.body(new FileSystemResource(file.get()));
	}

	/** Grant of a valid token for this operation; a scheduled task must still be there. */
	private Optional<AgentFileGrant> grantFor(String token, Operation operation) {
		Optional<AgentFileGrant> grant = tokens.verify(token).filter(g -> g.operation() == operation);
		if (grant.isPresent() && grant.get().scheduled() && task(grant.get().taskId()).isEmpty()) {
			return Optional.empty();
		}
		return grant;
	}

	/** The task, when it is there and not cancelled. */
	private Optional<TaskImpl> task(long taskId) {
		List<TaskImpl> tasks = taskRepository.findByTask(taskId);
		return tasks == null ? Optional.empty() : tasks.stream().filter(task -> !task.isDeleted()).findFirst();
	}
}
