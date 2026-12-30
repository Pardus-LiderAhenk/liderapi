package tr.org.lider.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableMethodSecurity(securedEnabled = true)
public class WebSecurityConfig {

    /** one year */
    static final long HSTS_MAX_AGE_SECONDS = 31536000;

    // HSTS covers every port of the host name (RFC 6797 8.3): with the web interface on 8443 next to
    // HTTP on 8080 the browser would turn http://<lider>:8080 into https://<lider>:8080 for a year, so
    // bookmarks and web-tls --geri-al stop working. Only for a Lider behind a reverse proxy on port 443.
    @Value("${lider.hsts.enabled:false}")
    private boolean hstsEnabled;

    @Autowired
    private JwtAuthEntryPoint unauthorizedHandler;

    // CORS settings come only from the properties file (/etc/lider/lider.properties), not from the database.
    // Allowed origins, comma-separated. Default * (any origin). Set exact origins to restrict.
    @Value("${lider.cors.allowed-origins:*}")
    private String[] allowedOrigins;

    @Value("${lider.cors.allowed-methods:*}")
    private String[] allowedMethods;

    @Value("${lider.cors.allowed-headers:*}")
    private String[] allowedHeaders;

    @Value("${lider.cors.max-age:3600}")
    private long corsMaxAge;

    /**
     * Paths open without a console login. /api/agent-file/** checks the file token of the agent itself
     * (AgentFileController).
     */
    public static final String[] PUBLIC_PATHS = {
            "/",
            "/api/auth/signin",
            "/api/auth/verify-otp",
            "/api/auth/refresh-token",
            "/api/forgot-password/**",
            "/index.html/**",
            "/css/**",
            "/js/**",
            "/img/**",
            "/fonts/**",
            "/favicon.ico",
            "/favicon.png",
//            "/tunnel",
//            "/tunnel/**",
            "/api/lider-info/**",
            "/liderws/**",
            "/api/agent-file/**" };

    @Bean
    public JwtAuthTokenFilter authenticationJwtTokenFilter() {
        return new JwtAuthTokenFilter();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(PUBLIC_PATHS)
                        .permitAll()
                        .requestMatchers("/tunnel").hasAnyRole("ADMIN", "REMOTE_ACCESS")
                        .requestMatchers("/tunnel/**").hasAnyRole("ADMIN", "REMOTE_ACCESS")
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        .requestMatchers("/api-docs/**").hasRole("ADMIN")
                        .requestMatchers("/swagger-ui/**").hasRole("ADMIN")
                        .requestMatchers("/v3/api-docs/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(unauthorizedHandler))
                // HSTS on HTTPS answers only, as by default; without includeSubDomains, so that other
                // services on names under the domain of Lider may still use HTTP (ZA-26122216004)
                .headers(headers -> headers
                        .httpStrictTransportSecurity(hsts -> {
                            if (hstsEnabled) {
                                hsts.includeSubDomains(false).maxAgeInSeconds(HSTS_MAX_AGE_SECONDS);
                            } else {
                                hsts.disable();
                            }
                        }));

        http.addFilterBefore(authenticationJwtTokenFilter(), UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of(allowedOrigins));
        config.setAllowedMethods(List.of(allowedMethods));
        config.setAllowedHeaders(List.of(allowedHeaders));
        config.setAllowCredentials(false);
        config.setMaxAge(corsMaxAge);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) throws Exception {
        return authConfig.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }
}