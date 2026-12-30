package tr.org.lider.entities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PluginTaskTest {

    @Test
    void pluginTaskToString_isMasked_butParameterMapIsNot() {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("RootPassword", "gizli");
        parameters.put("username", "ali");
        PluginTask task = new PluginTask();
        task.setParameterMap(parameters);

        String text = task.toString();

        assertFalse(text.contains("gizli"));
        assertTrue(text.contains("\"RootPassword\":\"********\""));
        assertTrue(text.contains("\"username\":\"ali\""));
        assertEquals("gizli", task.getParameterMap().get("RootPassword"));
    }
}
