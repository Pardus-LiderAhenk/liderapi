package tr.org.lider.security;

/**
 * What a file token lets an agent do: copy one file of one task.
 *
 * @param agentUid  uid of the agent, in lower case
 * @param taskId    id of the task the file belongs to
 * @param operation UPLOAD for a result the agent sends, DOWNLOAD for a file
 *                  the task gives to the agent
 * @param expiresAt epoch second after which the token is refused, or 0 for a
 *                  scheduled task, whose token lasts as long as the task
 */
public record AgentFileGrant(String agentUid, long taskId, Operation operation, long expiresAt) {

	public enum Operation {
		UPLOAD, DOWNLOAD
	}

	public boolean scheduled() {
		return expiresAt == 0;
	}
}
