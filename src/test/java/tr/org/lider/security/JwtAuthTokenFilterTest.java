package tr.org.lider.security;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import tr.org.lider.cache.EhCacheConfig;
import tr.org.lider.services.RefreshTokenService;
import tr.org.lider.services.SessionRevocationService;
import tr.org.lider.services.UserService;

/** A closed session must not reach the API with its token, although the token itself has not expired. */
// closes the cache manager, which is one for the whole JVM, before other tests create their own
@DirtiesContext
@SpringJUnitWebConfig(JwtAuthTokenFilterTest.Config.class)
class JwtAuthTokenFilterTest {

    private static final String SECRET = "dGVzdHNlY3JldA".repeat(10);

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({ WebSecurityConfig.class, JwtProvider.class, JwtAuthEntryPoint.class })
    static class Config {

        @Bean
        static PropertySourcesPlaceholderConfigurer properties() {
            PropertySourcesPlaceholderConfigurer configurer = new PropertySourcesPlaceholderConfigurer();
            MutablePropertySources sources = new MutablePropertySources();
            sources.addFirst(new MapPropertySource("test", Map.of("jwt.secret", SECRET, "jwt.expiration", "600")));
            configurer.setPropertySources(sources);
            return configurer;
        }

        @Bean(destroyMethod = "close")
        CacheManager cacheManager() {
            return new EhCacheConfig().getCacheManager();
        }

        @Bean
        TestController testController() {
            return new TestController();
        }
    }

    @RestController
    public static class TestController {
        @GetMapping("/api/protected")
        String protectedAddress() {
            return "data";
        }

        @GetMapping("/api/lider-info/version")
        String openAddress() {
            return "3.6.0";
        }
    }

    @MockitoBean
    private UserService userService;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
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
        when(userService.loadUserByUsername(anyString())).thenAnswer(call -> user(call.getArgument(0)));
    }

    @Test
    void activeSession_isAccepted() throws Exception {
        mvc.perform(get("/api/protected").header("Authorization", "Bearer " + login("alice")))
                .andExpect(status().isOk())
                .andExpect(content().string("data"));
    }

    @Test
    void closedSession_isRefused() throws Exception {
        String alice = login("alice");
        String bob = login("bob");

        new SessionRevocationService(cacheManager, jwtProvider, mock(RefreshTokenService.class)).revokeAll("alice");

        mvc.perform(get("/api/protected").header("Authorization", "Bearer " + alice))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
        mvc.perform(get("/api/protected").header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());
    }

    @Test
    void closedSession_stillReachesOpenAddresses() throws Exception {
        String token = login("carol");
        cacheManager.<String, String>getCache("userCache").remove(token);

        mvc.perform(get("/api/lider-info/version").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    /** What AuthController keeps of a login. */
    private String login(String username) {
        String token = jwtProvider.generateJwtToken(new UsernamePasswordAuthenticationToken(user(username), null));
        cacheManager.<String, String>getCache("userCache").put(token, AESHash.encrypt("password", SECRET + token));
        return token;
    }

    private static User user(String username) {
        return new User(username, "x", username, "surname", "dn", List.of("ROLE_USER"), null);
    }
}
