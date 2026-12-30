package tr.org.lider.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.stream.Stream;

import javax.cache.Cache;
import javax.cache.CacheManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tr.org.lider.mail.EmailService;
import tr.org.lider.mail.OTPService;
import tr.org.lider.security.JwtProvider;
import tr.org.lider.security.LoginParams;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.OperationLogService;
import tr.org.lider.services.RefreshTokenService;
import tr.org.lider.services.UserService;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock private CacheManager cacheManager;
    @Mock private Cache<String, String> userCache;
    @Mock private Cache.Entry<String, String> callerEntry;
    @Mock private Cache.Entry<String, String> otherEntry;
    @Mock private AuthenticationManager authenticationManager;
    @Mock private OperationLogService operationLogService;
    @Mock private JwtProvider jwtProvider;
    @Mock private ConfigurationService configurationService;
    @Mock private RefreshTokenService refreshTokenService;
    @Mock private UserService userService;
    @Mock private OTPService otpService;
    @Mock private EmailService emailService;

    @InjectMocks
    private AuthController authController;

    @BeforeEach
    void setup() {
        SecurityContextHolder.clearContext();
    }

    private static LoginParams loginParams(String username, String password) {
        LoginParams loginParams = new LoginParams();
        loginParams.setUsername(username);
        loginParams.setPassword(password);
        return loginParams;
    }

    private static Stream<AuthenticationException> credentialFailures() {
        return Stream.of(new BadCredentialsException("bad credentials"),
                new UsernameNotFoundException("user not found"),
                new LockedException("account locked"),
                new DisabledException("account disabled"));
    }

    @ParameterizedTest
    @MethodSource("credentialFailures")
    void authenticateUser_authenticationFailure_returnsUnauthorized(AuthenticationException failure) {
        when(authenticationManager.authenticate(any(Authentication.class))).thenThrow(failure);

        ResponseEntity<?> response = authController.authenticateUser(loginParams("user1", "secret"));

        assertEquals(401, response.getStatusCode().value());
        assertEquals("Invalid username or password.", response.getBody());
    }

    @ParameterizedTest
    @MethodSource("credentialFailures")
    void verifyOtp_authenticationFailure_returnsUnauthorized(AuthenticationException failure) {
        when(authenticationManager.authenticate(any(Authentication.class))).thenThrow(failure);

        ResponseEntity<?> response = authController.verifyOtp(loginParams("user1", "wrong"), "123456");

        assertEquals(401, response.getStatusCode().value());
        assertEquals("Invalid username or password.", response.getBody());
    }

    @Test
    void logout_ofAnotherUser_isRefusedAndClosesNothing() throws Exception {
        loginAsOperator();

        logoutMvc().perform(post("/api/auth/logout").param("username", "admin"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(refreshTokenService, cacheManager, operationLogService);
    }

    // null: no parameter; the console sends the uid of LDAP, which may differ in case from the typed name
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "operator", "Operator" })
    void logout_closesOnlyOwnSessions(String username) throws Exception {
        loginAsOperator();
        when(cacheManager.<String, String>getCache("userCache")).thenReturn(userCache);
        doCallRealMethod().when(userCache).forEach(any());
        when(userCache.iterator()).thenReturn(List.of(callerEntry, otherEntry).iterator());
        when(callerEntry.getKey()).thenReturn("caller-token");
        when(otherEntry.getKey()).thenReturn("other-token");
        when(jwtProvider.getUserNameFromJwtToken("caller-token")).thenReturn("operator");
        when(jwtProvider.getUserNameFromJwtToken("other-token")).thenReturn("admin");

        var request = post("/api/auth/logout");
        if (username != null) {
            request.param("username", username);
        }
        logoutMvc().perform(request).andExpect(status().isOk());

        verify(refreshTokenService).deleteAllRefreshTokensForUser("operator");
        verifyNoMoreInteractions(refreshTokenService);
        verify(userCache).remove("caller-token");
        verify(userCache).remove("password_operator");
        verify(userCache, never()).remove("other-token");
        verify(userCache, never()).remove("password_admin");
    }

    private static void loginAsOperator() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "operator", null, AuthorityUtils.createAuthorityList("ROLE_USER")));
    }

    private MockMvc logoutMvc() {
        return MockMvcBuilders.standaloneSetup(authController).build();
    }
}
