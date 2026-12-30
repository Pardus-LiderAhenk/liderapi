package tr.org.lider.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import javax.cache.CacheManager;

import jakarta.servlet.Filter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import tr.org.lider.services.UserService;

/**
 * Security headers of the filter chain of {@link WebSecurityConfig} without lider.hsts.enabled
 * (ZA-26122216004). {@link WebSecurityConfigHstsTest} has it on.
 */
@SpringJUnitWebConfig(WebSecurityConfigHeadersTest.Config.class)
class WebSecurityConfigHeadersTest {

    private static final String HSTS = "Strict-Transport-Security";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import(WebSecurityConfig.class)
    static class Config {

        @Bean
        static PropertySourcesPlaceholderConfigurer properties() {
            PropertySourcesPlaceholderConfigurer configurer = new PropertySourcesPlaceholderConfigurer();
            MutablePropertySources sources = new MutablePropertySources();
            sources.addFirst(new MapPropertySource("test", Map.of("jwt.secret", "test", "jwt.expiration", "3600")));
            configurer.setPropertySources(sources);
            return configurer;
        }

        @Bean
        JwtAuthEntryPoint jwtAuthEntryPoint() {
            return new JwtAuthEntryPoint();
        }

        @Bean
        VersionController versionController() {
            return new VersionController();
        }
    }

    /** an address open without a login, as /api/lider-info/version is */
    @RestController
    public static class VersionController {
        @GetMapping("/api/lider-info/version")
        String version() {
            return "3.6.0";
        }
    }

    // what the JWT filter of the chain uses
    @MockitoBean
    private JwtProvider jwtProvider;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private CacheManager cacheManager;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(springSecurityFilterChain).build();
    }

    @Test
    void httpsResponse_hasNoHstsByDefault() throws Exception {
        // HSTS covers every port of the name: http://<lider>:8080 would become https://<lider>:8080
        mvc.perform(get("/api/lider-info/version").secure(true))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HSTS))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void httpResponse_hasNoHsts() throws Exception {
        mvc.perform(get("/api/lider-info/version").secure(false))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HSTS));
    }
}
