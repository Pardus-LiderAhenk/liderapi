package tr.org.lider.messaging.messages;

import java.util.Date;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import tr.org.lider.messaging.enums.LiderMessageType;

/**
 * Tells an agent whether LDAP took the password it sent. The agent writes the password to its own files only
 * after a success with the request id it sent.
 */
@JsonIgnoreProperties(ignoreUnknown = true, value = { "recipient" })
public class AgentPasswordResponseMessageImpl implements ILiderMessage {

	private static final long serialVersionUID = -2318840631561870927L;

	public static final String STATUS_SUCCESS = "success";
	public static final String STATUS_ERROR = "error";

	private final String recipient;
	private final String status;
	private final String requestId;
	private final Date timestamp;

	public AgentPasswordResponseMessageImpl(String recipient, String status, String requestId, Date timestamp) {
		this.recipient = recipient;
		this.status = status;
		this.requestId = requestId;
		this.timestamp = timestamp;
	}

	@Override
	public LiderMessageType getType() {
		return LiderMessageType.CHANGE_AGENT_PASSWORD_RESPONSE;
	}

	@Override
	public String getRecipient() {
		return recipient;
	}

	public String getStatus() {
		return status;
	}

	public String getRequestId() {
		return requestId;
	}

	@Override
	public Date getTimestamp() {
		return timestamp;
	}

	@Override
	public String toString() {
		return "AgentPasswordResponseMessageImpl [recipient=" + recipient + ", status=" + status + ", requestId="
				+ requestId + "]";
	}
}
