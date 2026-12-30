package tr.org.lider.entities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

import jakarta.persistence.Convert;
import tr.org.lider.security.EncryptedBlobConverter;

class TaskImplEncryptionTest {

    @Test
    void parameterMapIsStoredThroughTheEncryptingConverter() throws Exception {
        Convert convert = TaskImpl.class.getDeclaredField("parameterMapBlob").getAnnotation(Convert.class);
        assertNotNull(convert, "parameterMapBlob has no @Convert");
        assertEquals(EncryptedBlobConverter.class, convert.converter());
    }
}
