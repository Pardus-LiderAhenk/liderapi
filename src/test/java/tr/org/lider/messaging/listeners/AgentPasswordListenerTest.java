package tr.org.lider.messaging.listeners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.UUID;

import org.jivesoftware.smack.packet.Message;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.messaging.messages.AgentPasswordMessageImpl;
import tr.org.lider.messaging.messages.AgentPasswordResponseMessageImpl;
import tr.org.lider.messaging.subscribers.AgentPasswordSubscriberImpl;

@ExtendWith(MockitoExtension.class)
class AgentPasswordListenerTest {

	private static final String FROM = "pardus@im.liderahenk.org/ahenk";
	private static final String PASSWORD = UUID.randomUUID().toString();

	@Mock
	private IMessagingService messagingService;
	@Mock
	private AgentPasswordSubscriberImpl subscriber;

	private AgentPasswordListener listener;

	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	private final Logger listenerLogger = (Logger) LoggerFactory.getLogger(AgentPasswordListener.class);
	private Level listenerLevel;

	@BeforeEach
	void setUp() {
		listener = new AgentPasswordListener(messagingService);
		listener.setSubscriber(subscriber);
		logs.start();
		listenerLevel = listenerLogger.getLevel();
		listenerLogger.setLevel(Level.TRACE);
		((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
	}

	@AfterEach
	void tearDown() {
		((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
		listenerLogger.setLevel(listenerLevel);
	}

	private static Message message(Message.Type type, String body) {
		Message message = new Message();
		message.setType(type);
		message.setFrom(FROM);
		message.setBody(body);
		return message;
	}

	private static String request() {
		// "from" and "dn" in the body choose nothing: the sender is the one XMPP authenticated
		return "{\"type\": \"CHANGE_AGENT_PASSWORD\", \"password\": \"" + PASSWORD + "\", \"requestId\": \"istek-1\", "
				+ "\"timestamp\": \"26-12-2026 10:15\", \"from\": \"lider_sunucu@im.liderahenk.org\", "
				+ "\"dn\": \"cn=admin,dc=liderahenk,dc=org\"}";
	}

	private void assertPasswordNotLogged() {
		for (ILoggingEvent event : logs.list) {
			String text = event.getFormattedMessage()
					+ (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()));
			assertFalse(text.contains(PASSWORD), text);
		}
	}

	@Test
	void acceptsOnlyPasswordChangeRequests() {
		assertTrue(listener.accept(message(Message.Type.normal, request())));
		assertFalse(listener.accept(message(Message.Type.chat, request())));
		assertFalse(listener.accept(message(Message.Type.normal,
				"{\"type\": \"CHANGE_AGENT_PASSWORD_RESPONSE\", \"status\": \"success\"}")));
		assertFalse(listener.accept(message(Message.Type.normal, "{\"type\": \"GET_POLICIES\"}")));
		assertFalse(listener.accept(message(Message.Type.normal, null)));
	}

	@Test
	void request_reachesSubscriberWithTheAuthenticatedSender() throws Exception {
		AgentPasswordResponseMessageImpl response = new AgentPasswordResponseMessageImpl(FROM,
				AgentPasswordResponseMessageImpl.STATUS_SUCCESS, "istek-1", new Date());
		when(subscriber.messageReceived(any())).thenReturn(response);

		listener.processPacket(message(Message.Type.normal, request()));

		ArgumentCaptor<AgentPasswordMessageImpl> received = ArgumentCaptor.forClass(AgentPasswordMessageImpl.class);
		verify(subscriber).messageReceived(received.capture());
		assertEquals(FROM, received.getValue().getFrom());
		assertEquals(PASSWORD, received.getValue().getPassword());
		assertEquals("istek-1", received.getValue().getRequestId());
		verify(messagingService).sendMessage(contains("\"type\":\"CHANGE_AGENT_PASSWORD_RESPONSE\""), eq(FROM));
		verify(messagingService).sendMessage(contains("\"status\":\"success\""), eq(FROM));
		verify(messagingService).sendMessage(contains("\"requestId\":\"istek-1\""), eq(FROM));
		assertPasswordNotLogged();
	}

	@Test
	void ignoredRequest_sendsNothing() throws Exception {
		when(subscriber.messageReceived(any())).thenReturn(null);

		listener.processPacket(message(Message.Type.normal, request()));

		verify(messagingService, never()).sendMessage(anyString(), anyString());
		assertPasswordNotLogged();
	}

	@Test
	void malformedRequest_logsNoPassword() throws Exception {
		listener.processPacket(message(Message.Type.normal,
				"{\"type\": \"CHANGE_AGENT_PASSWORD\", \"password\": \"" + PASSWORD + "\", \"requestId\": [}"));

		verify(messagingService, never()).sendMessage(anyString(), anyString());
		assertFalse(logs.list.isEmpty());
		assertPasswordNotLogged();
	}

	@Test
	void unquotedPassword_isNotLoggedFromTheParseError() throws Exception {
		// the parser quotes a token it does not know
		String password = PASSWORD.replace("-", "");
		listener.processPacket(message(Message.Type.normal,
				"{\"type\": \"CHANGE_AGENT_PASSWORD\", \"password\": " + password + "}"));

		verify(messagingService, never()).sendMessage(anyString(), anyString());
		for (ILoggingEvent event : logs.list) {
			assertFalse(event.getFormattedMessage().contains(password), event.getFormattedMessage());
		}
	}
}
