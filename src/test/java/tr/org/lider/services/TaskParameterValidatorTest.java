package tr.org.lider.services;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import tr.org.lider.entities.PluginTask;

class TaskParameterValidatorTest {

    private final TaskParameterValidator validator = new TaskParameterValidator();

    private static PluginTask task(String commandId, String key, Object value) {
        PluginTask task = new PluginTask();
        task.setCommandId(commandId);
        Map<String, Object> parameters = new HashMap<>();
        parameters.put(key, value);
        task.setParameterMap(parameters);
        return task;
    }

    /** Runs the message the same way as agents up to 2.0.4, with printf instead of zenity */
    private static String showOnOldAgent(String wireMessage) throws IOException, InterruptedException {
        String command = "sh -c \"printf '%s' '" + wireMessage + "'\"";
        Process process = new ProcessBuilder("sh", "-c", command).start();
        String output = new String(process.getInputStream().readAllBytes(), UTF_8);
        process.waitFor();
        return output;
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", " ", "bash;id", "$(id)", "`id`", "a b", "-V", "--help", "a|b", "bash\nid", "a/b", "ağ" })
    void checkPackage_rejectsInvalidName(String name) {
        PluginTask task = task("CHECK_PACKAGE", "packageName", name);
        InvalidTaskParameterException e = assertThrows(InvalidTaskParameterException.class,
                () -> validator.validateAndNormalize(task));
        assertEquals("Paket adı geçersiz karakter içeriyor.", e.getMessage());
    }

    @ParameterizedTest
    @CsvSource({ "firefox-esr,firefox-esr", "' libc6:amd64 ',libc6:amd64", "libstdc++6,libstdc++6", "python3.11,python3.11" })
    void checkPackage_trimsAndAcceptsValidName(String given, String expected) {
        PluginTask task = task("CHECK_PACKAGE", "packageName", given);
        validator.validateAndNormalize(task);
        assertEquals(expected, task.getParameterMap().get("packageName"));
    }

    /** The agent converts the command id to lower case, so "check_package" runs the same task */
    @ParameterizedTest
    @ValueSource(strings = { "check_package", "Check_Package", "CHECK_PAC\u212AAGE" })
    void commandId_isComparedLikeTheAgentDoes(String commandId) {
        PluginTask task = task(commandId, "packageName", "bash;id");
        assertThrows(InvalidTaskParameterException.class, () -> validator.validateAndNormalize(task));
    }

    @Test
    void nonTextValues_areRejected() {
        assertThrows(InvalidTaskParameterException.class,
                () -> validator.validateAndNormalize(task("CHECK_PACKAGE", "packageName", List.of("bash"))));
        assertThrows(InvalidTaskParameterException.class,
                () -> validator.validateAndNormalize(task("EXECUTE_XMESSAGE", "message", Map.of("a", "$(id)"))));
        assertThrows(InvalidTaskParameterException.class,
                () -> validator.validateAndNormalize(task("EXECUTE_XMESSAGE", "message", null)));
    }

    @Test
    void missingParameterMap_isRejected() {
        PluginTask task = new PluginTask();
        task.setCommandId("CHECK_PACKAGE");
        assertThrows(InvalidTaskParameterException.class, () -> validator.validateAndNormalize(task));
    }

    @ParameterizedTest
    @ValueSource(strings = { "Merhaba", "$(id)", "`id`", "100$", "a\\b", "\\", "'; id; '", "\"; id; \"", "$HOME ${PATH}",
            "satır1\nsatır2", "Türkçe ğüşiöç", "--help", "\\$(id)", "'\"'\"'$(id)", "a\\\\b", "!! && || #" })
    void xmessage_isShownLiterallyOnOldAgents(String message) throws Exception {
        PluginTask task = task("EXECUTE_XMESSAGE", "message", message);
        validator.validateAndNormalize(task);
        assertEquals(message, showOnOldAgent((String) task.getParameterMap().get("message")));
    }

    @Test
    void xmessage_commandDoesNotRunOnOldAgents(@TempDir Path directory) throws Exception {
        Path marker = directory.resolve("poc");
        PluginTask task = task("EXECUTE_XMESSAGE", "message", "$(touch " + marker + ")");
        // proves that the same text is executed without the fix
        showOnOldAgent((String) task.getParameterMap().get("message"));
        assertEquals(true, Files.deleteIfExists(marker));

        validator.validateAndNormalize(task);
        showOnOldAgent((String) task.getParameterMap().get("message"));
        assertFalse(Files.exists(marker));
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '~', value = { "Ali'\\''nin,Ali'nin", "\"\\\"\"not\"\\\"\",\"not\"" })
    void xmessage_undoesEscapesOfTheConsole(String fromConsole, String shown) throws Exception {
        PluginTask task = task("EXECUTE_XMESSAGE", "message", fromConsole);
        validator.validateAndNormalize(task);
        assertEquals(shown, showOnOldAgent((String) task.getParameterMap().get("message")));
    }

    @Test
    void unknownCommands_areNotTouched() {
        PluginTask task = task("EXECUTE_SCRIPT", "SCRIPT_CONTENTS", "echo $(id); 'x'");
        validator.validateAndNormalize(task);
        assertEquals(Map.of("SCRIPT_CONTENTS", "echo $(id); 'x'"), task.getParameterMap());

        PluginTask withoutCommand = new PluginTask();
        validator.validateAndNormalize(withoutCommand);
        assertNull(withoutCommand.getParameterMap());
    }

    @Test
    void unmodifiableParameterMap_isSupported() {
        PluginTask task = task("CHECK_PACKAGE", "packageName", null);
        task.setParameterMap(Collections.unmodifiableMap(Map.of("packageName", " bash ", "packageVersion", "1")));
        validator.validateAndNormalize(task);
        assertEquals(Map.of("packageName", "bash", "packageVersion", "1"), task.getParameterMap());
    }

    private static PluginTask adLogin(String key, Object value) {
        PluginTask task = task("EXECUTE_AD_LOGIN", "domain_name", "ornek.local");
        task.getParameterMap().putAll(Map.of("hostname", "dc1.ornek.local", "ip_address", "10.0.0.1",
                "ad_username", "Administrator", "admin_password", "P$1\"x", "dynamic_dns_update", true));
        task.getParameterMap().put(key, value);
        return task;
    }

    private static PluginTask ldapLogin(String key, Object value) {
        PluginTask task = task("EXECUTE_LDAP_LOGIN", "server-address", "ldap.ornek.local");
        task.getParameterMap().putAll(Map.of("dn", "dc=ornek,dc=local"));
        task.getParameterMap().put("admin-dn", null);
        task.getParameterMap().put("admin-password", null);
        task.getParameterMap().put(key, value);
        return task;
    }

    private void assertRejected(String message, PluginTask task) {
        assertEquals(message, assertThrows(InvalidTaskParameterException.class,
                () -> validator.validateAndNormalize(task)).getMessage());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", ",", "dc1; id", "$(id)", "dc1\nx", "dc1 && id", "dc1,`id`", "-V", "dc1 dc2", "a..b",
            "dc1\n", "dc1'" })
    void adLogin_rejectsInvalidHostName(String value) {
        assertRejected("Active Directory sunucu adı geçersiz.", adLogin("hostname", value));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "a.local&&id", "a.local\n10.0.0.1 x", "$(id)", "a local", "-a.local" })
    void adLogin_rejectsInvalidDomain(String value) {
        assertRejected("Etki alanı adı geçersiz.", adLogin("domain_name", value));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "10.0.0.999", "10.0.0", "10.0.0.1;id", "ornek.local", "10.0.0.1\n", "10.0.0.1,x", "1:2:z",
            "::1;id", "010.0.0.1x" })
    void adLogin_rejectsInvalidIpAddress(String value) {
        assertRejected("IP adresi geçersiz.", adLogin("ip_address", value));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "-U", "admin;id", "$(id)", "admin\nx", "a b", "admin'" })
    void adLogin_rejectsInvalidUserName(String value) {
        assertRejected("Active Directory kullanıcı adı geçersiz.", adLogin("ad_username", value));
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "admin@ornek.local", "ORNEK\\admin", "yönetici.şube", "svc-join_1" })
    void adLogin_acceptsUserName(String value) {
        PluginTask task = adLogin("ad_username", value);
        validator.validateAndNormalize(task);
        assertEquals(value, task.getParameterMap().get("ad_username"));
    }

    @Test
    void adLogin_keepsLists() {
        PluginTask task = adLogin("hostname", "dc1.ornek.local, DC_2");
        task.getParameterMap().put("ip_address", " 10.0.0.1 , fd00::2 ");
        validator.validateAndNormalize(task);
        assertEquals("dc1.ornek.local,DC_2", task.getParameterMap().get("hostname"));
        assertEquals("10.0.0.1,fd00::2", task.getParameterMap().get("ip_address"));
        assertEquals("P$1\"x", task.getParameterMap().get("admin_password"));
        assertEquals(true, task.getParameterMap().get("dynamic_dns_update"));
    }

    @Test
    void adLogin_toleratesSpacesAndTrailingComma() {
        PluginTask task = adLogin("hostname", " dc1, ");
        task.getParameterMap().put("ip_address", "10.0.0.1,");
        task.getParameterMap().put("domain_name", "ornek.local ");
        task.getParameterMap().put("ad_username", " admin");
        validator.validateAndNormalize(task);
        assertEquals("dc1", task.getParameterMap().get("hostname"));
        assertEquals("10.0.0.1", task.getParameterMap().get("ip_address"));
        assertEquals("ornek.local", task.getParameterMap().get("domain_name"));
        assertEquals("admin", task.getParameterMap().get("ad_username"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "ldap.ornek.local", "10.0.0.5", "ldap_1", "ldap.ornek.local:1389", "fd00::5" })
    void ldapLogin_acceptsServer(String value) {
        PluginTask task = ldapLogin("server-address", value);
        validator.validateAndNormalize(task);
        assertEquals(value, task.getParameterMap().get("server-address"));
        assertNull(task.getParameterMap().get("admin-password"));
    }

    @Test
    void ldapLogin_trimsServerAddress() {
        // typed by the administrator on the settings page
        PluginTask task = ldapLogin("server-address", " ldap.ornek.local ");
        validator.validateAndNormalize(task);
        assertEquals("ldap.ornek.local", task.getParameterMap().get("server-address"));
    }

    @Test
    void ldapLogin_rejectsInvalidValues() {
        assertRejected("LDAP sunucu adresi geçersiz.", ldapLogin("server-address", "ldap;id"));
        assertRejected("LDAP sunucu adresi geçersiz.", ldapLogin("server-address", null));
        assertRejected("LDAP DN değeri geçersiz.", ldapLogin("dn", "dc=a\naccess_provider = permit"));
        assertRejected("LDAP DN değeri geçersiz.", ldapLogin("dn", null));
        assertRejected("LDAP DN değeri geçersiz.", ldapLogin("dn", " "));
        assertRejected("LDAP DN değeri geçersiz.", ldapLogin("admin-dn", "cn=a\u2028x"));
        assertRejected("LDAP DN değeri geçersiz.", ldapLogin("admin-dn", List.of("cn=a")));
        assertRejected("LDAP parolası geçersiz.", ldapLogin("admin-password", "a\nldap_uri = ldap://x"));
    }

    @Test
    void ldapLogin_acceptsUnusualDn() {
        // written to sssd.conf, not to a shell
        PluginTask task = ldapLogin("admin-dn", "cn=pc-1,ou=Ankara'daki PC'ler (B Blok) & Ar-Ge,dc=ornek,dc=local");
        validator.validateAndNormalize(task);
        assertEquals("cn=pc-1,ou=Ankara'daki PC'ler (B Blok) & Ar-Ge,dc=ornek,dc=local",
                task.getParameterMap().get("admin-dn"));
    }

    private static PluginTask network(String key, Object value) {
        PluginTask task = task("ADD_NETWORK", "type", "STATIC");
        task.getParameterMap().putAll(Map.of("name", "eth0", "ip", "10.0.0.5", "netmask", "255.255.255.0",
                "gateway", "10.0.0.1", "is_active", true));
        task.getParameterMap().put(key, value);
        return task;
    }

    @Test
    void addNetwork_rejectsInvalidFields() {
        for (Object value : Arrays.asList("10.0.0.1\npost-up id", "10.0.0.1\u2028x", "", null, "fd00::1", 5)) {
            assertRejected("Ağ geçidi geçersiz.", network("gateway", value));
            assertRejected("IP adresi geçersiz.", network("ip", value));
        }
        for (Object value : Arrays.asList("255.255.255.0\nup id", "255.0.255.0", "0.0.0.255", "33", "", null, 24)) {
            assertRejected("Ağ maskesi geçersiz.", network("netmask", value));
        }
        for (Object value : Arrays.asList("eth0\nup id", "eth0 inet", "", null, "-a", "wlx0011223344556")) {
            assertRejected("Ağ arayüzü adı geçersiz.", network("name", value));
        }
        assertRejected("Ağ arayüzü türü geçersiz.", network("type", "STATIC\nx"));
        assertRejected("Ağ arayüzü türü geçersiz.", network("type", null));
    }

    @Test
    void addNetwork_trimsValues() {
        PluginTask task = network("ip", " 10.0.0.5 ");
        task.getParameterMap().putAll(Map.of("name", " eth0:1", "netmask", "24 ", "gateway", "10.0.0.1 "));
        validator.validateAndNormalize(task);
        assertEquals(Map.of("type", "STATIC", "name", "eth0:1", "ip", "10.0.0.5", "netmask", "24", "gateway",
                "10.0.0.1", "is_active", true), task.getParameterMap());
    }

    @ParameterizedTest
    @ValueSource(strings = { "DHCP", "LOOPBACK" })
    void addNetwork_addressIsOptionalForOtherTypes(String type) {
        PluginTask task = network("type", type);
        // the console sends empty strings, other clients may leave them out
        task.getParameterMap().put("ip", "");
        task.getParameterMap().put("netmask", null);
        task.getParameterMap().remove("gateway");
        validator.validateAndNormalize(task);

        // not used by the agent, but it must not carry a line break either
        task.getParameterMap().put("ip", "x\ny");
        assertRejected("IP adresi geçersiz.", task);
    }

    @Test
    void networkTasks_rejectInvalidValues() {
        assertRejected("IP adresi geçersiz.", task("ADD_DNS", "ip", "10.0.0.1\nsearch evil"));
        assertRejected("IP adresi geçersiz.", task("ADD_DNS", "ip", "dns.a.local"));
        assertRejected("Etki alanı adı geçersiz.", task("ADD_DOMAIN", "domain", "a.local\nnameserver 6.6.6.6"));
        assertRejected("Etki alanı adı geçersiz.", task("ADD_DOMAIN", "domain", ""));
        PluginTask host = task("ADD_HOST", "ip", "10.0.0.1");
        host.getParameterMap().put("hostname", "srv1\n6.6.6.6 bank");
        assertRejected("Makine adı geçersiz.", host);
        host.getParameterMap().putAll(Map.of("hostname", "srv1", "ip", "10.0.0.1\n6.6.6.6 bank"));
        assertRejected("IP adresi geçersiz.", host);
    }

    @Test
    void networkTasks_acceptValidValues() {
        PluginTask dns = task("ADD_DNS", "ip", " fd00::53 ");
        validator.validateAndNormalize(dns);
        assertEquals("fd00::53", dns.getParameterMap().get("ip"));

        PluginTask domain = task("ADD_DOMAIN", "domain", "a.local b.local ");
        validator.validateAndNormalize(domain);
        assertEquals("a.local b.local", domain.getParameterMap().get("domain"));

        PluginTask host = task("ADD_HOST", "ip", "10.0.0.1");
        host.getParameterMap().put("hostname", "srv1 srv_1.a.local");
        validator.validateAndNormalize(host);
        assertEquals("srv1 srv_1.a.local", host.getParameterMap().get("hostname"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "DELETE_NETWORK", "DELETE_DNS", "DELETE_DOMAIN", "DELETE_HOST" })
    void deleteTasks_acceptOldRecordsButNoLineBreak(String command) {
        // records written before the validation can still be deleted
        PluginTask task = task(command, "hostname", "srv1\tşube !x");
        task.getParameterMap().put("ip", null);
        task.getParameterMap().put("is_active", true);
        validator.validateAndNormalize(task);
        assertEquals("srv1\tşube !x", task.getParameterMap().get("hostname"));

        task.getParameterMap().put("ip", "10.0.0.1\nx");
        assertRejected("Görev parametresi geçersiz karakter içeriyor.", task);
    }
}
