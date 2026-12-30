package tr.org.lider.ldap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import java.util.UUID;

import org.apache.directory.api.ldap.model.entry.Modification;
import org.apache.directory.api.ldap.model.entry.ModificationOperation;
import org.apache.directory.api.ldap.model.exception.LdapException;
import org.apache.directory.api.ldap.model.exception.LdapNoSuchObjectException;
import org.apache.directory.ldap.client.api.LdapConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;

/**
 * Agents change their password from the XMPP thread, where no console user is logged in:
 * Lider writes with its own account and the value never reaches the log (ZA-26122214001).
 */
class LDAPServiceImplReplaceAsAdminTest {

	private static final String DN = "cn=pardus,ou=Agents,dc=liderahenk,dc=org";
	private static final String PASSWORD = UUID.randomUUID().toString();

	private LDAPServiceImpl service;
	private LdapConnection connection;
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(LDAPServiceImpl.class);
	private Level serviceLevel;

	@BeforeEach
	void setUp() throws Exception {
		service = spy(new LDAPServiceImpl());
		connection = mock(LdapConnection.class);
		doReturn(connection).when(service).getConnectionForAdmin();
		doNothing().when(service).releaseConnection(any());
		logs.start();
		serviceLevel = serviceLogger.getLevel();
		serviceLogger.setLevel(Level.TRACE);
		((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
	}

	@AfterEach
	void tearDown() {
		((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
		serviceLogger.setLevel(serviceLevel);
	}

	private void assertValueNotLogged() {
		for (ILoggingEvent event : logs.list) {
			String text = event.getFormattedMessage()
					+ (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()));
			assertFalse(text.contains(PASSWORD), text);
		}
	}

	@Test
	void replacesOnlyThatAttributeWithTheAccountOfLider() throws Exception {
		service.replaceAttributeAsAdmin(DN, "userPassword", PASSWORD);

		ArgumentCaptor<Modification> sent = ArgumentCaptor.forClass(Modification.class);
		verify(connection).modify(eq(DN), sent.capture());
		assertEquals(1, sent.getAllValues().size());
		assertEquals(ModificationOperation.REPLACE_ATTRIBUTE, sent.getValue().getOperation());
		assertEquals("userPassword", sent.getValue().getAttribute().getUpId());
		assertEquals(PASSWORD, sent.getValue().getAttribute().getString());
		verify(service, never()).getConnection();
		verify(service).releaseConnection(connection);
		assertValueNotLogged();
	}

	@Test
	void refusedOrMissingEntry_throws() throws Exception {
		doThrow(new LdapNoSuchObjectException("no such object: " + DN + " " + PASSWORD)).when(connection)
				.modify(eq(DN), any(Modification.class));

		assertThrows(LdapException.class, () -> service.replaceAttributeAsAdmin(DN, "userPassword", PASSWORD));

		verify(service).releaseConnection(connection);
		assertValueNotLogged();
	}
}
