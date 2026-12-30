package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tr.org.lider.entities.ConfigImpl;
import tr.org.lider.models.ConfigParams;
import tr.org.lider.repositories.ConfigRepository;
import tr.org.lider.security.SecretCipher;

@ExtendWith(MockitoExtension.class)
class ConfigurationServiceTest {

    private static final String JWT_SECRET = "jwt-secret-of-the-installation";
    private static final List<String> SECRET_FIELDS = Arrays.asList("ldapPassword", "xmppPassword",
            "fileServerPassword", "mailPassword", "adAdminPassword");

    @Mock
    private ConfigRepository configRepository;

    @Spy
    private MockEnvironment env = new MockEnvironment();

    @Spy
    private SecretCipher secretCipher = new SecretCipher("", JWT_SECRET);

    @InjectMocks
    private ConfigurationService service;

    private final ObjectMapper mapper = new ObjectMapper();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    /** the liderConfigParams row as the database holds it */
    private ConfigImpl row;

    @BeforeEach
    void setUp() {
        service.destroyConfigParams();
        lenient().when(configRepository.findByName("liderConfigParams")).thenAnswer(i -> Optional.ofNullable(row));
        lenient().when(configRepository.save(any(ConfigImpl.class))).thenAnswer(i -> {
            ConfigImpl saved = i.getArgument(0);
            row = new ConfigImpl(saved.getName(), saved.getValue());
            return row;
        });
        logs.start();
        ((Logger) LoggerFactory.getLogger(ConfigurationService.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(ConfigurationService.class)).detachAppender(logs);
        service.destroyConfigParams();
    }

    private static ConfigParams params() {
        ConfigParams params = new ConfigParams();
        params.setLdapServer("192.168.56.135");
        params.setLdapPassword("LabParola1");
        params.setXmppPassword("Xmpp parola'2");
        params.setFileServerPassword("dosya$3");
        params.setMailPassword("posta\"4");
        params.setAdAdminPassword("ğüşİ5");
        return params;
    }

    private void storeLegacy(ConfigParams params) throws Exception {
        row = new ConfigImpl("liderConfigParams", mapper.writeValueAsString(params));
    }

    private JsonNode stored() throws Exception {
        return mapper.readTree(row.getValue());
    }

    @Test
    void update_storesEncryptedSecrets() throws Exception {
        storeLegacy(new ConfigParams());

        ConfigParams returned = service.updateConfigParams(params());

        for (String field : SECRET_FIELDS) {
            assertTrue(stored().get(field).asText().startsWith("enc:v1:"), field);
        }
        assertEquals("192.168.56.135", stored().get("ldapServer").asText());
        assertEquals("LabParola1", returned.getLdapPassword());
        assertEquals("ğüşİ5", returned.getAdAdminPassword());
        assertEquals("posta\"4", service.getConfigParams().getMailPassword());
    }

    @Test
    void update_leavesNullAndEmptyPasswordsAsTheyAre() throws Exception {
        storeLegacy(new ConfigParams());
        ConfigParams params = params();
        params.setMailPassword(null);
        params.setFileServerPassword("");

        service.updateConfigParams(params);

        assertTrue(stored().get("mailPassword").isNull());
        assertEquals("", stored().get("fileServerPassword").asText());
        assertNull(service.getConfigParams().getMailPassword());
        assertEquals("", service.getConfigParams().getFileServerPassword());
    }

    @Test
    void read_legacyPlainJson() throws Exception {
        storeLegacy(params());

        ConfigParams read = service.getConfigParams();

        assertEquals("LabParola1", read.getLdapPassword());
        assertEquals("Xmpp parola'2", read.getXmppPassword());
        assertEquals("dosya$3", read.getFileServerPassword());
        assertEquals("posta\"4", read.getMailPassword());
        assertEquals("ğüşİ5", read.getAdAdminPassword());
    }

    @Test
    void noPassword_doesNotTouchCache() throws Exception {
        storeLegacy(params());

        ConfigParams shown = service.getConfigParamasNoPassword();

        assertNull(shown.getLdapPassword());
        assertNull(shown.getXmppPassword());
        assertNull(shown.getFileServerPassword());
        assertNull(shown.getMailPassword());
        assertNull(shown.getAdAdminPassword());
        assertEquals("192.168.56.135", shown.getLdapServer());
        assertNotSame(service.getConfigParams(), shown);
        assertEquals("LabParola1", service.getConfigParams().getLdapPassword());
        assertEquals("ğüşİ5", service.getConfigParams().getAdAdminPassword());
    }

    @Test
    void undecryptableSecret_becomesNullWithError() throws Exception {
        ConfigParams params = params();
        params.setLdapPassword(new SecretCipher("", "jwt-secret-of-another-installation").encrypt("LabParola1"));
        storeLegacy(params);

        ConfigParams read = service.getConfigParams();

        assertNull(read.getLdapPassword());
        assertEquals("Xmpp parola'2", read.getXmppPassword());
        assertTrue(logs.list.stream().anyMatch(e -> e.getLevel() == Level.ERROR
                && e.getFormattedMessage().contains("ldapPassword")), "error log names the field");
    }

    @Test
    void migrate_encryptsOnce() throws Exception {
        storeLegacy(params());

        service.migrateSecrets();
        service.migrateSecrets();

        verify(configRepository, times(1)).save(any(ConfigImpl.class));
        for (String field : SECRET_FIELDS) {
            assertTrue(stored().get(field).asText().startsWith("enc:v1:"), field);
        }
        assertEquals("192.168.56.135", stored().get("ldapServer").asText());
        assertEquals("LabParola1", service.getConfigParams().getLdapPassword());
    }

    @Test
    void migrate_withoutConfigurationDoesNothing() {
        row = null;

        service.migrateSecrets();

        verify(configRepository, never()).save(any(ConfigImpl.class));
    }

    @Test
    void encryptionDisabled_restoresPlainText() throws Exception {
        storeLegacy(new ConfigParams());
        service.updateConfigParams(params());
        env.setProperty("lider.encryption.enabled", "false");

        service.migrateSecrets();

        assertEquals("LabParola1", stored().get("ldapPassword").asText());
        assertEquals("ğüşİ5", stored().get("adAdminPassword").asText());
        service.updateConfigParams(params());
        assertEquals("Xmpp parola'2", stored().get("xmppPassword").asText());
        assertEquals("LabParola1", service.getConfigParams().getLdapPassword());
    }

    @Test
    void encryptionDisabled_keepsUndecryptableValue() throws Exception {
        String foreign = new SecretCipher("", "jwt-secret-of-another-installation").encrypt("LabParola1");
        ConfigParams params = params();
        params.setLdapPassword(foreign);
        storeLegacy(params);
        env.setProperty("lider.encryption.enabled", "false");

        service.migrateSecrets();

        assertEquals(foreign, stored().get("ldapPassword").asText());
        assertFalse(stored().get("xmppPassword").asText().startsWith("enc:v1:"));
    }
}
