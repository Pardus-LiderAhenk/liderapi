package tr.org.lider.controllers;

import javax.cache.Cache;
import javax.cache.CacheManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import tr.org.lider.entities.OperationType;
import tr.org.lider.entities.RefreshTokenImpl;
import tr.org.lider.security.AESHash;
import tr.org.lider.security.JwtProvider;
import tr.org.lider.security.JwtResponse;
import tr.org.lider.security.LoginParams;
import tr.org.lider.security.User;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.OperationLogService;
import tr.org.lider.services.RefreshTokenService;
import tr.org.lider.services.UserService;
import tr.org.lider.mail.EmailService;
import tr.org.lider.mail.OTPService;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "authenticate", description = "Authentication Rest Service")
public class AuthController {

    private static final Logger logger = LoggerFactory.getLogger(AuthController.class);

    private final CacheManager cacheManager;
    private final AuthenticationManager authenticationManager;
    private final OperationLogService operationLogService;
    private final JwtProvider jwtProvider;
    private final ConfigurationService configurationService;
    private final RefreshTokenService refreshTokenService;
    private final UserService userService;
    private final OTPService otpService;
    private final EmailService emailService;

    @Value("${jwt.secret}")
    private String jwtSecret;

    public AuthController(CacheManager cacheManager,
                          AuthenticationManager authenticationManager,
                          OperationLogService operationLogService,
                          JwtProvider jwtProvider,
                          ConfigurationService configurationService,
                          RefreshTokenService refreshTokenService,
                          UserService userService,
                          OTPService otpService,
                          EmailService emailService) {
        this.cacheManager = cacheManager;
        this.authenticationManager = authenticationManager;
        this.operationLogService = operationLogService;
        this.jwtProvider = jwtProvider;
        this.configurationService = configurationService;
        this.refreshTokenService = refreshTokenService;
        this.userService = userService;
        this.otpService = otpService;
        this.emailService = emailService;
    }

    @PostMapping("/signin")
    @Operation(summary = "User Sign-In", description = "Authenticate user and issue JWT.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Authentication successful."),
            @ApiResponse(responseCode = "400", description = "Invalid request."),
            @ApiResponse(responseCode = "401", description = "Invalid username or password.", content = @Content(schema = @Schema(implementation = String.class))),
            @ApiResponse(responseCode = "500", description = "Internal Server Error.", content = @Content(schema = @Schema(implementation = String.class)))
    })
    public ResponseEntity<?> authenticateUser(@Valid @RequestBody LoginParams loginParams) {
        try {
            Authentication authentication = authenticateUserCredentials(loginParams);
            SecurityContextHolder.getContext().setAuthentication(authentication);
            User userPrincipal = (User) authentication.getDetails();

            if (configurationService.getIsTwoFactorEnabled() != null && configurationService.getIsTwoFactorEnabled()) {
                String email = userPrincipal.getMail();
                if (email == null) {
                    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                            .body("Mail attribute is missing for the user.");
                }
                String otp = otpService.generateOTP(email);
                if (emailService.sendOTPEmail(email, otp)) {
                    logger.info("OTP sent to email: {}", email);
                    return ResponseEntity.ok(new JwtResponse(true, configurationService.getOtpExpiryDuration()));
                } else {
                    logger.error("Failed to send OTP to email: {}", email);
                    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to send OTP.");
                }
            } else {
                String jwt = jwtProvider.generateJwtToken(authentication);
                cacheJwtToken(jwt, loginParams.getPassword());
                operationLogService.saveOperationLog(OperationType.LOGIN, "User logged in", null);
                refreshTokenService.deleteAllRefreshTokensForUser(userPrincipal.getUsername());
                RefreshTokenImpl refreshToken = refreshTokenService.createRefreshToken(userPrincipal.getUsername());
                return ResponseEntity.ok(new JwtResponse(jwt, userPrincipal.getUsername(), refreshToken.getToken()));
            }
        } catch (AuthenticationException ex) {
            return handleAuthenticationException(ex, loginParams.getUsername());
        }
    }

    @PostMapping("/verify-otp")
    @Operation(summary = "Verify OTP", description = "Verify OTP and issue JWT token upon successful verification.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "JWT issued successfully."),
            @ApiResponse(responseCode = "400", description = "Invalid request or OTP."),
            @ApiResponse(responseCode = "401", description = "Invalid username or password."),
            @ApiResponse(responseCode = "500", description = "Internal Server Error.")
    })
    public ResponseEntity<?> verifyOtp(@Valid @RequestBody LoginParams loginParams, @RequestParam String otp) {
        try {
            Authentication authentication = authenticateUserCredentials(loginParams);
            SecurityContextHolder.getContext().setAuthentication(authentication);
            User userPrincipal = (User) authentication.getDetails();
            String email = userPrincipal.getMail();
            if (email == null) {
                return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                        .body("Mail attribute is missing for the user.");
            }
            if (!otpService.validateOTP(email, otp)) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid or expired OTP.");
            }

            String jwt = jwtProvider.generateJwtToken(authentication);
            cacheJwtToken(jwt, loginParams.getPassword());
            operationLogService.saveOperationLog(OperationType.LOGIN, "User logged in", null);
            refreshTokenService.deleteAllRefreshTokensForUser(userPrincipal.getUsername());
            RefreshTokenImpl refreshToken = refreshTokenService.createRefreshToken(userPrincipal.getUsername());

            return ResponseEntity.ok(new JwtResponse(jwt, userPrincipal.getUsername(), refreshToken.getToken()));
        } catch (AuthenticationException ex) {
            return handleAuthenticationException(ex, loginParams.getUsername());
        }
    }

    @PostMapping("/logout")
    @Operation(summary = "Logout", description = "Log out the user and invalidate all their tokens.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "User logged out successfully."),
            @ApiResponse(responseCode = "401", description = "Authentication required."),
            @ApiResponse(responseCode = "403", description = "The username is not of the logged in user."),
            @ApiResponse(responseCode = "500", description = "Internal Server Error.")
    })
    public ResponseEntity<?> logout(@RequestParam(required = false) String username) {
        try {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !authentication.isAuthenticated()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No authenticated user found.");
            }

            String currentUsername = authentication.getName();
            // The console sends the uid of LDAP, the token keeps the name as it was typed at login
            if (username != null && !username.equalsIgnoreCase(currentUsername)) {
                logger.warn("Logout denied. User: {} Target user: {}", currentUsername, username.replaceAll("[\\r\\n]", "_"));
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Only own sessions can be closed.");
            }

            refreshTokenService.deleteAllRefreshTokensForUser(currentUsername);

            Cache<String, String> cache = cacheManager.getCache("userCache");
            if (cache != null) {
                cache.forEach(entry -> {
                    try {
                        String tokenUsername = jwtProvider.getUserNameFromJwtToken(entry.getKey());
                        if (currentUsername.equals(tokenUsername)) {
                            operationLogService.saveOperationLog(OperationType.LOGOUT, "User logged out", null);
                            cache.remove(entry.getKey());
                        }
                    } catch (Exception e) {
                        logger.warn("Error processing cache entry during logout: {}", e.getMessage());
                    }
                });
                String passwordKey = "password_" + currentUsername;
                cache.remove(passwordKey);
            }
            SecurityContextHolder.clearContext();

//            operationLogService.saveOperationLog(OperationType.LOGOUT, "User logged out", null);

            return ResponseEntity.ok("Logout successful.");
        } catch (Exception e) {
            logger.error("Error during logout: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body("Error during logout: " + e.getMessage());
        }
    }

    @PostMapping("/refresh-token")
    @Operation(summary = "Refresh Token", description = "Generate a new JWT token using a refresh token.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "New JWT issued successfully."),
            @ApiResponse(responseCode = "400", description = "Invalid refresh token."),
            @ApiResponse(responseCode = "401", description = "Refresh token expired or unauthorized."),
            @ApiResponse(responseCode = "500", description = "Internal Server Error.")
    })
    public ResponseEntity<?> refreshToken(@RequestParam String refreshToken) {
        try {
            RefreshTokenImpl token = refreshTokenService.findByToken(refreshToken);
            if (token == null) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Refresh token not found.");
            }

            if (!refreshTokenService.validateRefreshToken(token)) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Refresh token has expired.");
            }

            User userDetails = userService.loadUserByUsername(token.getUsername());

            //TODO password must get from db not cache
            String cachedPassword = getCachedPassword(token.getUsername());

            userDetails.setPasswordHashed(userDetails.getPassword());
            userDetails.setPassword(cachedPassword);

            UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(userDetails, cachedPassword, userDetails.getAuthorities());
            authentication.setDetails(userDetails);

            SecurityContextHolder.getContext().setAuthentication(authentication);

            String jwt = jwtProvider.generateJwtToken(authentication);
            cacheJwtToken(jwt, cachedPassword);
            logger.info("called refresh token: {}", token.getUsername());
            return ResponseEntity.ok(new JwtResponse(jwt, token.getUsername(), refreshToken));
        } catch (Exception e) {
            logger.error("Error refreshing token: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body("Error refreshing token: " + e.getMessage());
        }
    }

    private Authentication authenticateUserCredentials(LoginParams loginParams) {
        return authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        loginParams.getUsername().trim(),
                        loginParams.getPassword().trim()
                )
        );
    }

    private void cacheJwtToken(String jwt, String password) {
        String encryptedToken = AESHash.encrypt(password, jwtSecret + jwt);
        Cache<String, String> cache = cacheManager.getCache("userCache");
        cache.put(jwt, encryptedToken);

        String passwordKey = "password_" + jwtProvider.getUserNameFromJwtToken(jwt);
        cache.put(passwordKey, password);
    }

    private String getCachedPassword(String username) {
        try {
            Cache<String, String> cache = cacheManager.getCache("userCache");
            if (cache != null) {
                String passwordKey = "password_" + username;
                String cachedPassword = cache.get(passwordKey);
                if (cachedPassword != null) {
                    return cachedPassword;
                } else {
                    throw new RuntimeException("No cached password found for username " + username);
                }
            } else {
                throw new RuntimeException("Cache 'userCache' not found");
            }
        } catch (Exception e) {
            logger.error("Error retrieving cached password for user {}: {}", username, e.getMessage(), e);
            throw e;
        }
    }

    private ResponseEntity<String> handleAuthenticationException(AuthenticationException ex, String username) {
        if (ex instanceof BadCredentialsException || ex instanceof UsernameNotFoundException
                || ex instanceof AccountStatusException) {
            logger.warn("Authentication rejected for username: {}. Reason: {}", username, ex.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid username or password.");
        }
        logger.error("Authentication failed for username: {}. Reason: {}", username, ex.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Authentication failed.");
    }
}
