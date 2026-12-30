package tr.org.lider.message.service;

import java.security.Principal;

import javax.cache.Cache;
import javax.cache.CacheManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AccountStatusUserDetailsChecker;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Component;

import tr.org.lider.security.JwtProvider;
import tr.org.lider.security.User;
import tr.org.lider.services.UserService;

/**
 * Authenticates STOMP connections with the JWT and lets a user subscribe only to their own task channel.
 * /liderws is open in the HTTP filter chain, so this is the only access control on it. A rejected frame
 * gets an ERROR frame and the connection is closed.
 * @author <a href="mailto:haydar.urdogan@tubitak.gov.tr">Haydar Urdoğan</a>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 99)
public class WsJwtChannelInterceptor implements ChannelInterceptor {

    private static final Logger logger = LoggerFactory.getLogger(WsJwtChannelInterceptor.class);

    private static final String TASK_DESTINATION_PREFIX = "/liderws/task/";
    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtProvider jwtProvider;
    private final UserService userService;
    private final CacheManager cacheManager;

    /**
     * UserService is lazy: through LDAP and XMPP it depends on WsMessageSender, which needs WsConfig and
     * so this class.
     */
    public WsJwtChannelInterceptor(JwtProvider jwtProvider, @Lazy UserService userService, CacheManager cacheManager) {
        this.jwtProvider = jwtProvider;
        this.userService = userService;
        this.cacheManager = cacheManager;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            // Heartbeats carry no STOMP command
            return message;
        }

        StompCommand command = accessor.getCommand();
        switch (command) {
            // STOMP is the other name of CONNECT in STOMP 1.1 and later
            case CONNECT, STOMP -> accessor.setUser(authenticate(accessor));
            case SUBSCRIBE -> checkSubscription(accessor);
            case UNSUBSCRIBE, DISCONNECT -> { }
            default -> {
                // Clients only listen: the simple broker would deliver a SEND to the subscribers
                logger.warn("WebSocket {} rejected: clients may not send it. Session: {}", command, accessor.getSessionId());
                throw new AccessDeniedException("STOMP command is not allowed");
            }
        }
        return message;
    }

    private Principal authenticate(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            logger.warn("WebSocket CONNECT rejected: missing Authorization token");
            throw new BadCredentialsException("Token is required");
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        if (!jwtProvider.validateJwtToken(token)) {
            logger.warn("WebSocket CONNECT rejected: invalid or expired JWT");
            throw new BadCredentialsException("Token is invalid");
        }
        // Logout removes the token from the cache, as JwtAuthTokenFilter expects for HTTP
        Cache<String, String> cache = cacheManager.getCache("userCache");
        if (cache == null || cache.get(token) == null) {
            logger.warn("WebSocket CONNECT rejected: JWT not found in cache");
            throw new BadCredentialsException("Token is not active");
        }

        User user = userService.loadUserByUsername(jwtProvider.getUserNameFromJwtToken(token));
        new AccountStatusUserDetailsChecker().check(user);

        // Task results go to the LDAP uid (getName), not to the login name as it was typed (getUsername)
        String uid = user.getName();
        if (uid == null || uid.isBlank()) {
            throw new BadCredentialsException("User has no uid");
        }
        return () -> uid;
    }

    private void checkSubscription(StompHeaderAccessor accessor) {
        String uid = accessor.getUser() != null ? accessor.getUser().getName() : null;
        // Exact match: patterns such as /liderws/** are rejected too
        if (uid == null || !(TASK_DESTINATION_PREFIX + uid).equals(accessor.getDestination())) {
            logger.warn("WebSocket SUBSCRIBE rejected: user {} may not subscribe to {}", uid, accessor.getDestination());
            throw new AccessDeniedException("Subscription is not allowed");
        }
    }
}
