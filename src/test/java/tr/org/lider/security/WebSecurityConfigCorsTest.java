package tr.org.lider.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;

class WebSecurityConfigCorsTest {

    private CorsConfiguration corsFor(String... origins) {
        WebSecurityConfig securityConfig = new WebSecurityConfig();
        ReflectionTestUtils.setField(securityConfig, "allowedOrigins", origins);
        ReflectionTestUtils.setField(securityConfig, "allowedMethods", new String[] {"GET", "POST", "PUT", "DELETE", "PATCH"});
        ReflectionTestUtils.setField(securityConfig, "allowedHeaders", new String[] {"Authorization", "Content-Type"});
        ReflectionTestUtils.setField(securityConfig, "corsMaxAge", 1800L);
        return securityConfig.corsConfigurationSource()
                .getCorsConfiguration(new MockHttpServletRequest("POST", "/api/auth/signin"));
    }

    @Test
    void allowsOnlyDefinedOrigins() {
        CorsConfiguration config = corsFor("https://lider.example.org/", "http://localhost:8081");

        assertEquals("https://lider.example.org", config.checkOrigin("https://lider.example.org"));
        assertEquals("http://localhost:8081", config.checkOrigin("http://localhost:8081"));
        assertNull(config.checkOrigin("https://evil.example.com"));
        assertEquals(Boolean.FALSE, config.getAllowCredentials());
        assertEquals(1800L, config.getMaxAge());
    }

    @Test
    void wildcardOriginNeverUsesCredentials() {
        CorsConfiguration config = corsFor("*");

        assertEquals("*", config.checkOrigin("https://any.example.com"));
        assertEquals(Boolean.FALSE, config.getAllowCredentials());
    }
}
