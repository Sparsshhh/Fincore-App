package com.sparsh.fincore.config;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.sparsh.fincore.auth.TokenService;
import com.sparsh.fincore.common.FincoreMetrics;
import com.sparsh.fincore.ratelimit.RateLimiters;
import jakarta.servlet.DispatcherType;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

/** Wiring only, no business logic. */
@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class SecurityConfig {

    /** The Content-Security-Policy of the web app's page (decision 0036). */
    static final String WEB_APP_CSP = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
            + "connect-src 'self'; font-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; "
            + "frame-ancestors 'none'";

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, SecurityErrorHandlers errors, RateLimiters limiters,
                                    JsonErrorWriter errorWriter, FincoreMetrics metrics) throws Exception {
        http
                // Decision 0032: per-user limits, as soon as the token has said who is asking.
                .addFilterAfter(new UserRateLimitFilter(limiters, errorWriter, metrics), BearerTokenAuthenticationFilter.class)
                .csrf(AbstractHttpConfigurer::disable)          // bearer tokens; the one cookie is SameSite=Strict (AuthController)
                // Decision 0036. The web app's page may load scripts, styles and data from this origin only, and may
                // not be framed. Its build has no inline script, so nothing needs 'unsafe-inline'. Only on the page:
                // Swagger UI has its own needs and keeps the default headers.
                .headers(h -> h.addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                        request -> "GET".equals(request.getMethod()) && PublicEndpoints.isWebAppPage(RequestPaths.of(request)),
                        new StaticHeadersWriter("Content-Security-Policy", WEB_APP_CSP))))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(a -> a
                        // Decision 0037. When something fails outside a controller (a filter, the firewall, the
                        // container), the server forwards to /error to write the answer. That forward is the server's
                        // own (a client cannot send an ERROR dispatch), so it is let through: otherwise a public request
                        // has no token there and a real 500 or 400 reached the client as 401 "Authentication is required".
                        // A client asking for /error itself is an ordinary request and still needs a token.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(PublicEndpoints.INSTANCE).permitAll()
                        // Swagger paths are opened in Milestone 4, when springdoc is actually added.
                        // Decision 0033: health is public (above); metrics and every other actuator path are for operators.
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors))
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(bearerTokenResolver())
                        .jwt(j -> j.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors));
        return http.build();
    }

    /**
     * The resource-server filter runs before the authorization rules, so an expired or garbage
     * Authorization header would be rejected with 401 even on a public path. A client whose token
     * just expired must still be able to log in, so public paths ignore the header entirely.
     */
    private static BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();
        return request -> PublicEndpoints.INSTANCE.matches(request) ? null : delegate.resolve(request);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    JwtEncoder jwtEncoder(JwtProperties properties) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(signingKey(properties)));
    }

    @Bean
    JwtDecoder jwtDecoder(JwtProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(signingKey(properties))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        // Default validators check expiry and not-before; add the issuer check.
        OAuth2TokenValidator<Jwt> validator = new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(TokenService.ISSUER));
        decoder.setJwtValidator(validator);
        return decoder;
    }

    /** Maps the "role" claim (USER or ADMIN) to the authority ROLE_USER or ROLE_ADMIN. */
    private JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            String role = jwt.getClaimAsString("role");
            return role == null
                    ? List.<GrantedAuthority>of()
                    : List.<GrantedAuthority>of(new SimpleGrantedAuthority("ROLE_" + role));
        });
        return converter;
    }

    private static SecretKey signingKey(JwtProperties properties) {
        return new SecretKeySpec(properties.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
}
