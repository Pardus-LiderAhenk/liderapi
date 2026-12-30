package tr.org.lider.services;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import tr.org.lider.messaging.enums.Protocol;
import tr.org.lider.messaging.messages.FileServerConf;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.security.AgentFileGrant;
import tr.org.lider.security.AgentFileGrant.Operation;
import tr.org.lider.security.AgentFileTokenService;

/**
 * Decides which task message carries file server settings, and which ones.
 * Only the tasks that really move a file get them. With
 * lider.agent-file.transfer=lider, agents that can copy files with Lider itself
 * (ahenk 2.1.0 and later) get a file token of the task instead of the file
 * server account; older agents keep the account.
 */
@Service
public class FileServerConfProvider {

	/**
	 * Tasks whose agent uploads its result to the file server
	 * (INSTALLED_PACKAGES, GET_SERVICES) or downloads a file from it
	 * (MULTIPLE-FILE-TRANSFER).
	 */
	static final Set<String> FILE_TASKS = Set.of("INSTALLED_PACKAGES", "GET_SERVICES", "MULTIPLE-FILE-TRANSFER");

	/** first ahenk version that copies files with Lider itself */
	static final List<Integer> LIDER_TRANSFER_SINCE = List.of(2, 1, 0);

	/** how long the token of a task that is not scheduled lasts; an agent may get the task late */
	static final Duration TOKEN_LIFETIME = Duration.ofDays(7);

	@Autowired
	private ConfigurationService configService;

	@Autowired
	private AgentRepository agentRepository;

	@Autowired
	private AgentFileTokenService tokens;

	/** ssh: every agent gets the file server account; lider: agents that can get a file token */
	@Value("${lider.agent-file.transfer:ssh}")
	private String transfer;

	/** address agents reach Lider at */
	@Value("${lider.agent-file.url:${lider.url:}}")
	private String liderUrl;

	/**
	 * Returns the file server settings for the task message, or null when the
	 * task does not move a file.
	 *
	 * @param commandClsId command of the task
	 * @param agentUid     uid of the agent the message is sent to
	 * @param taskId       id of the task
	 * @param scheduled    true when the agent runs the task later by its cron
	 *                     expression
	 */
	public FileServerConf forTask(String commandClsId, String agentUid, Long taskId, boolean scheduled) {
		if (commandClsId == null || !FILE_TASKS.contains(commandClsId)) {
			return null;
		}
		if (taskId != null && usesLiderTransfer(agentUid)) {
			Operation operation = "MULTIPLE-FILE-TRANSFER".equals(commandClsId) ? Operation.DOWNLOAD
					: Operation.UPLOAD;
			long expiresAt = scheduled ? 0 : Instant.now().plus(TOKEN_LIFETIME).getEpochSecond();
			Map<String, Object> parameters = new LinkedHashMap<>();
			parameters.put("url", liderUrl.trim());
			parameters.put("token", tokens.issue(
					new AgentFileGrant(agentUid.toLowerCase(Locale.ROOT), taskId, operation, expiresAt)));
			return new FileServerConf(parameters, Protocol.LIDER);
		}
		return configService.getFileServerConf(agentUid.toLowerCase());
	}

	private boolean usesLiderTransfer(String agentUid) {
		return "lider".equalsIgnoreCase(transfer) && liderUrl != null && !liderUrl.isBlank()
				&& AgentVersions.isAtLeast(AgentVersions.of(agentRepository, agentUid), LIDER_TRANSFER_SINCE);
	}
}
