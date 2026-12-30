package tr.org.lider.utils;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static tr.org.lider.utils.SensitiveDataMasker.mask;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class SensitiveDataMaskerTest {

    @Test
    void nestedObjectsAndArrays_areMasked() {
        assertEquals("{\"a\":{\"admin-password\":\"********\"},\"b\":[{\"RootPassword\":\"********\"}],\"x\":1}",
                mask("{\"a\":{\"admin-password\":\"p\"},\"b\":[{\"RootPassword\":\"q\"}],\"x\":1}"));
    }

    @Test
    void nullAndBooleanValues_areKept() {
        String raw = "{\"password\":null,\"isPasswordSet\":true}";
        assertSame(raw, mask(raw));
    }

    @Test
    void numbersAndEmptyText_underSensitiveKeys() {
        assertEquals("{\"pin_secret\":\"********\",\"token\":\"\"}", mask("{\"pin_secret\":1234,\"token\":\"\"}"));
    }

    @Test
    void textUnderSensitiveKeyHoldingAList_isMasked() {
        assertEquals("{\"passwords\":[\"********\",\"********\"]}", mask("{\"passwords\":[\"a\",\"b\"]}"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "passwd", "parola", "clientSecret", "accessToken", "pkey", "privateKey", "authKey", "PASSWORD" })
    void allSensitiveKeys_areMasked(String key) {
        assertEquals("{\"" + key + "\":\"********\"}", mask("{\"" + key + "\":\"gizli\"}"));
    }

    @Test
    void otherKeys_areKept() {
        String raw = "{\"username\":\"ali\",\"script\":\"echo merhaba\",\"tokenCount\":3}";
        assertEquals("{\"username\":\"ali\",\"script\":\"echo merhaba\",\"tokenCount\":\"********\"}", mask(raw));
        String plain = "{\"username\":\"ali\",\"script\":\"echo merhaba\"}";
        assertSame(plain, mask(plain));
    }

    @Test
    void keyValueText_isMasked() {
        assertEquals("user=a&password=********&x=1", mask("user=a&password=gizli&x=1"));
        assertEquals("adminPassword: ******** host=dc1", mask("adminPassword: gizli host=dc1"));
    }

    @Test
    void plainText_isKept() {
        assertEquals("düz metin", mask("düz metin"));
        assertEquals("", mask(""));
        assertNull(mask((String) null));
    }

    @Test
    void jsonValueThatIsKeyValueText_isMasked() {
        assertEquals("{\"url\":\"ldap://dc1?password=********\"}", mask("{\"url\":\"ldap://dc1?password=gizli\"}"));
    }

    @Test
    void bytes_areMaskedAsUtf8() {
        byte[] raw = "{\"parola\":\"çok gizli\",\"ad\":\"Işık\"}".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals("{\"parola\":\"********\",\"ad\":\"Işık\"}".getBytes(StandardCharsets.UTF_8), mask(raw));
        assertNull(mask((byte[]) null));
    }

    @Test
    void containsSecret_findsSensitiveKeys() {
        assertTrue(SensitiveDataMasker.containsSensitiveKey("{\"RootPassword\":\"q\"}"));
        assertFalse(SensitiveDataMasker.containsSensitiveKey("{\"username\":\"ali\"}"));
        assertFalse(SensitiveDataMasker.containsSensitiveKey(null));
    }

    @Test
    void scriptContents_stayInTheLog() {
        String raw = "{\"SCRIPT_TYPE\":\"BASH\",\"SCRIPT_CONTENTS\":\"#!/bin/bash\\napt-get update\\necho bitti\",\"SCRIPT_PARAMS\":\"\"}";
        assertSame(raw, mask(raw));
        assertEquals("{\"SCRIPT_CONTENTS\":\"mysql -u root --password=******** -e 'show databases'\"}",
                mask("{\"SCRIPT_CONTENTS\":\"mysql -u root --password=gizli -e 'show databases'\"}"));
    }

    static Stream<String> largeOrCraftedText() {
        String longWord = "a1".repeat(125000);
        return Stream.of(
                "token " + longWord, // a long word after a sensitive word, no separator
                "tokenpassword".repeat(20000), // sensitive words one after the other
                "{\"note\":\"token " + longWord + "\"}"); // the same inside a JSON text value
    }

    // Registration messages are masked before the sender is known: crafted text must not use up the CPU
    @ParameterizedTest
    @MethodSource("largeOrCraftedText")
    void largeOrCraftedText_isMaskedInLinearTime(String raw) {
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> mask(raw));
    }

    @Test
    void secretAfterALongKey_isStillMasked() {
        String key = "x".repeat(200) + "Password";
        assertEquals(key + "=******** user=ali", mask(key + "=Gizli16 user=ali"));
    }
}
