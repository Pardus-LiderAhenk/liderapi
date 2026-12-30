package tr.org.lider.messaging.listeners;

import java.text.SimpleDateFormat;
import java.util.regex.Pattern;

import org.jivesoftware.smack.SmackException.NotConnectedException;
import org.jivesoftware.smack.StanzaListener;
import org.jivesoftware.smack.filter.StanzaFilter;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.packet.Stanza;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.messaging.messages.AgentPasswordMessageImpl;
import tr.org.lider.messaging.messages.AgentPasswordResponseMessageImpl;
import tr.org.lider.messaging.subscribers.AgentPasswordSubscriberImpl;

/**
 * Takes the new password an agent sends for its own account (ZA-26122214001) and answers the sender. The body
 * carries a password, so it is never logged.
 */
public class AgentPasswordListener implements StanzaListener, StanzaFilter {

	private static final Logger logger = LoggerFactory.getLogger(AgentPasswordListener.class);

	private static final Pattern messagePattern = Pattern.compile(".*\\\"type\\\"\\s*:\\s*\\\"CHANGE_AGENT_PASSWORD\\\".*",
			Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

	private final IMessagingService messagingService;

	private AgentPasswordSubscriberImpl subscriber;

	public AgentPasswordListener(IMessagingService messagingService) {
		this.messagingService = messagingService;
	}

	@Override
	public boolean accept(Stanza stanza) {
		if (stanza instanceof Message) {
			Message msg = (Message) stanza;
			// All messages from agents are type normal
			return Message.Type.normal.equals(msg.getType()) && msg.getBody() != null
					&& messagePattern.matcher(msg.getBody()).matches();
		}
		return false;
	}

	@Override
	public void processPacket(Stanza packet) throws NotConnectedException {
		if (!(packet instanceof Message) || subscriber == null) {
			return;
		}
		Message msg = (Message) packet;
		logger.info("Agent password change requested by {}", msg.getFrom());
		try {
			ObjectMapper mapper = new ObjectMapper();
			mapper.setDateFormat(new SimpleDateFormat("dd-MM-yyyy HH:mm"));
			AgentPasswordMessageImpl message = mapper.readValue(msg.getBody(), AgentPasswordMessageImpl.class);
			// whose password changes is the one XMPP authenticated, whatever the body says
			message.setFrom(msg.getFrom());

			AgentPasswordResponseMessageImpl response = subscriber.messageReceived(message);
			if (response != null) {
				messagingService.sendMessage(new ObjectMapper().writeValueAsString(response), msg.getFrom());
			}
		} catch (JsonProcessingException e) {
			// the message of a parse error quotes a token of the body it does not know
			logger.error("Agent password message of {} could not be read: {}", msg.getFrom(), e.getClass().getSimpleName());
		} catch (Exception e) {
			logger.error(e.getMessage(), e);
		}
	}

	public void setSubscriber(AgentPasswordSubscriberImpl subscriber) {
		this.subscriber = subscriber;
	}
}
