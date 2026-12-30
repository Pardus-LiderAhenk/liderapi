package tr.org.lider.messaging.messages;

import java.util.Date;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import tr.org.lider.messaging.enums.AgentMessageType;

/**
 * The new password of the XMPP and LDAP account of an agent, sent over the session the agent opened with the
 * password it has (ZA-26122214001). Whose password changes is decided by the XMPP sender, never by the body.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class AgentPasswordMessageImpl implements IAgentMessage {

	private static final long serialVersionUID = 4826015193724459471L;

	private AgentMessageType type;

	private String from;

	private String password;

	private String requestId;

	private Date timestamp;

	@Override
	public AgentMessageType getType() {
		return type;
	}

	public void setType(AgentMessageType type) {
		this.type = type;
	}

	@Override
	public String getFrom() {
		return from;
	}

	public void setFrom(String from) {
		this.from = from;
	}

	public String getPassword() {
		return password;
	}

	public void setPassword(String password) {
		this.password = password;
	}

	public String getRequestId() {
		return requestId;
	}

	public void setRequestId(String requestId) {
		this.requestId = requestId;
	}

	@Override
	public Date getTimestamp() {
		return timestamp;
	}

	public void setTimestamp(Date timestamp) {
		this.timestamp = timestamp;
	}

	@Override
	public String toString() {
		return "AgentPasswordMessageImpl [from=" + from + ", requestId=" + requestId + ", timestamp=" + timestamp + "]";
	}
}
