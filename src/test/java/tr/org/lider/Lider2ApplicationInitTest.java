package tr.org.lider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;

import org.apache.directory.api.ldap.model.message.SearchScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.security.CustomPasswordEncoder;
import tr.org.lider.services.ConfigurationService;

@ExtendWith(MockitoExtension.class)
class Lider2ApplicationInitTest {

    @Mock
    private LDAPServiceImpl ldapService;

    @Mock
    private CustomPasswordEncoder encoder;

    @Mock
    private ConfigurationService configurationService;

    @InjectMocks
    private Lider2Application application;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void captureLogs() {
        logs.start();
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
    }

    private List<ILoggingEvent> warnings() {
        return logs.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN)).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = { "http://192.168.56.135:8080", " HTTP://lider.kurum.local:8080 " })
    void startup_withHttpUrl_warnsAndSaysHowToMove(String url) {
        // the password reset link and the file transfer of ahenk 2.1.0 use lider.url (ZA-26122216004)
        ReflectionTestUtils.setField(application, "liderURL", url);

        application.warnAboutPlainHttpUrl();

        assertEquals(1, warnings().size());
        assertTrue(warnings().get(0).getFormattedMessage().contains("web-tls"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "https://192.168.56.135:8443", "", " " })
    void startup_withHttpsOrNoUrl_warnsNothing(String url) {
        ReflectionTestUtils.setField(application, "liderURL", url);

        application.warnAboutPlainHttpUrl();

        assertTrue(warnings().isEmpty());
    }

    @Test
    void init_encryptsConfigurationSecretsBeforeUsingLdap() throws Exception {
        when(ldapService.findSubEntries(anyString(), any(String[].class), any(SearchScope.class)))
                .thenReturn(Collections.emptyList());

        application.init();

        InOrder order = inOrder(configurationService, ldapService);
        order.verify(configurationService).migrateSecrets();
        order.verify(ldapService).findSubEntries(anyString(), any(String[].class), any(SearchScope.class));
    }
}
