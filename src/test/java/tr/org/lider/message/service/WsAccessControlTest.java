package tr.org.lider.message.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.cache.Cache;
import javax.cache.CacheManager;

import org.apache.tomcat.websocket.server.WsSci;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import tr.org.lider.security.JwtProvider;
import tr.org.lider.security.User;
import tr.org.lider.services.UserService;

/** Sends raw STOMP frames to the real WebSocket configuration on a local port. */
class WsAccessControlTest {

    private static final Map<String, User> USERS = Map.of("alice", user("alice", "alice"), "Alice", user("Alice", "alice"));

    private static final Map<String, String> ACTIVE_TOKENS = new ConcurrentHashMap<>();

    private static AnnotationConfigServletWebServerApplicationContext context;
    private static WsMessageSender sender;

    @Configuration
    @EnableWebMvc
    @Import({ WsConfig.class, WsJwtChannelInterceptor.class, WsMessageSender.class, JwtProvider.class,
            UserServiceFactory.class })
    static class TestApp {

        @Bean
        static PropertySourcesPlaceholderConfigurer placeholders() {
            return new PropertySourcesPlaceholderConfigurer();
        }

        @Bean
        TomcatServletWebServerFactory webServer() {
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
            factory.addContextCustomizers(ctx -> ctx.addServletContainerInitializer(new WsSci(), null));
            return factory;
        }

        @Bean
        DispatcherServlet dispatcherServlet() {
            return new DispatcherServlet();
        }

        @Bean
        @SuppressWarnings("unchecked")
        CacheManager cacheManager() {
            Cache<Object, Object> cache = mock(Cache.class);
            when(cache.get(anyString())).thenAnswer(call -> ACTIVE_TOKENS.get(call.getArgument(0)));
            CacheManager manager = mock(CacheManager.class);
            when(manager.getCache("userCache")).thenReturn(cache);
            return manager;
        }
    }

    /** Needs WsMessageSender, as the real UserService does through LDAP and XMPP. */
    static class UserServiceFactory implements FactoryBean<UserService> {

        UserServiceFactory(WsMessageSender sender) {
            assertNotNull(sender);
        }

        @Override
        public UserService getObject() {
            UserService service = mock(UserService.class);
            when(service.loadUserByUsername(anyString())).thenAnswer(call -> USERS.get(call.getArgument(0)));
            return service;
        }

        @Override
        public Class<?> getObjectType() {
            return UserService.class;
        }
    }

    @BeforeAll
    static void start() {
        context = new AnnotationConfigServletWebServerApplicationContext();
        context.setAllowCircularReferences(false);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test",
                Map.of("jwt.secret", "dGVzdHNlY3JldA".repeat(10), "jwt.expiration", "600")));
        context.register(TestApp.class);
        context.refresh();
        sender = context.getBean(WsMessageSender.class);
    }

    @AfterAll
    static void stop() {
        context.close();
    }

    @ParameterizedTest
    @ValueSource(strings = { "CONNECT", "STOMP" })
    void connectionWithoutTokenIsRejected(String command) throws Exception {
        try (Client client = new Client()) {
            client.send(command + "\naccept-version:1.2\nhost:lider\n\n");
            client.expect("ERROR");
        }
    }

    @Test
    void invalidTokenIsRejected() throws Exception {
        try (Client client = new Client()) {
            client.connect("not.a.token");
            client.expect("ERROR");
        }
    }

    @Test
    void tokenIsRejectedAfterLogout() throws Exception {
        String token = login("alice");
        ACTIVE_TOKENS.remove(token);
        try (Client client = new Client()) {
            client.connect(token);
            client.expect("ERROR");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "/liderws/task/bob", "/liderws/task/**", "/liderws/**", "/liderws/*/bob",
            "/liderws/task/alice/**", "/liderws/task/" })
    void otherDestinationsAreRejected(String destination) throws Exception {
        try (Client client = new Client()) {
            client.connect(login("alice"));
            client.expect("CONNECTED");
            client.subscribe(destination);
            client.expect("ERROR");
        }
    }

    /** "Alice" is how the user typed the name, "alice" is the uid the results are sent to. */
    @ParameterizedTest
    @ValueSource(strings = { "alice", "Alice" })
    void userReceivesOwnResults(String loginName) throws Exception {
        try (Client client = new Client()) {
            client.connect(login(loginName));
            client.expect("CONNECTED");
            client.subscribe("/liderws/task/alice");
            assertTrue(client.receivesResult("result"));
        }
    }

    @Test
    void clientMayNotSend() throws Exception {
        try (Client victim = new Client(); Client attacker = new Client()) {
            victim.connect(login("alice"));
            victim.expect("CONNECTED");
            victim.subscribe("/liderws/task/alice");
            assertTrue(victim.receivesResult("first"));

            attacker.connect(login("alice"));
            attacker.expect("CONNECTED");
            attacker.send("SEND\ndestination:/liderws/task/alice\n\nforged");
            attacker.expect("ERROR");

            assertTrue(victim.receivesResult("second"));
            assertTrue(victim.seen.stream().noneMatch(frame -> frame.contains("forged")));
        }
    }

    private static User user(String username, String uid) {
        return new User(username, "x", uid, "surname", "uid=" + uid, List.of("ROLE_USER"), null);
    }

    private static String login(String loginName) {
        String token = context.getBean(JwtProvider.class)
                .generateJwtToken(new UsernamePasswordAuthenticationToken(USERS.get(loginName), null));
        ACTIVE_TOKENS.put(token, "x");
        return token;
    }

    private static class Client extends TextWebSocketHandler implements AutoCloseable {

        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final List<String> seen = new ArrayList<>();
        private final WebSocketSession session;

        Client() throws Exception {
            session = new StandardWebSocketClient()
                    .execute(this, "ws://localhost:" + context.getWebServer().getPort() + "/liderws/websocket")
                    .get(5, TimeUnit.SECONDS);
        }

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) {
            frames.add(message.getPayload());
        }

        void send(String frame) throws Exception {
            session.sendMessage(new TextMessage(frame + "\0"));
        }

        void connect(String token) throws Exception {
            send("CONNECT\naccept-version:1.2\nhost:lider\nAuthorization:Bearer " + token + "\n\n");
        }

        void subscribe(String destination) throws Exception {
            send("SUBSCRIBE\nid:1\ndestination:" + destination + "\n\n");
        }

        void expect(String command) throws Exception {
            String frame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(frame, "No frame came, expected " + command);
            assertEquals(command, frame.lines().findFirst().orElse(""));
        }

        /** The broker does not confirm a subscription, so the result is sent until it arrives. */
        boolean receivesResult(String text) throws Exception {
            for (int i = 0; i < 50; i++) {
                sender.sendMessage("/liderws/task/alice", Map.of("text", text));
                String frame;
                while ((frame = frames.poll(100, TimeUnit.MILLISECONDS)) != null) {
                    seen.add(frame);
                    if (frame.startsWith("MESSAGE") && frame.contains(text)) {
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        public void close() throws Exception {
            session.close();
        }
    }
}
