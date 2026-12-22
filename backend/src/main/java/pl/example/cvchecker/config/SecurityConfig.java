package pl.example.cvchecker.config;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Cognito-backed API security (docs/API.md §1.3).
 *
 * <p>Every {@code /api/**} request must carry a Cognito access token in
 * {@code Authorization: Bearer …}. The decoder validates the signature against the user pool JWKS,
 * the issuer, the expiry, and the app client id ({@code client_id} on access tokens, {@code aud} on
 * ID tokens). The user id used for data scoping is the token's {@code sub} claim
 * ({@link pl.example.cvchecker.security.CurrentUser}).
 *
 * <p>Active only with {@code cvchecker.security.enabled=true} (the default). Local dev and tests set
 * it to {@code false} and use {@link DevSecurityConfig} instead.
 */
@Configuration
@EnableWebSecurity
@ConditionalOnProperty(name = "cvchecker.security.enabled", havingValue = "true", matchIfMissing = true)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable()) // stateless bearer-token API
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/actuator/health", "/api/actuator/health/**", "/api/actuator/info",
                                "/error")
                        .permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(bearerTokenResolver())
                        .jwt(Customizer.withDefaults()));
        return http.build();
    }

    /**
     * Accepts the token from the {@code Authorization} header (REST) and from the
     * {@code access_token} query parameter (the SSE stream, because {@code EventSource} cannot send
     * headers). The token is short-lived and the endpoint is same-origin.
     */
    @Bean
    BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver resolver = new DefaultBearerTokenResolver();
        resolver.setAllowUriQueryParameter(true);
        return resolver;
    }

    @Bean
    JwtDecoder jwtDecoder(@Value("${cvchecker.security.issuer-uri:}") String issuerUri,
            @Value("${cvchecker.security.client-id:}") String clientId) {
        if (issuerUri.isBlank()) {
            throw new IllegalStateException(
                    "cvchecker.security.issuer-uri (COGNITO_ISSUER_URI) is required when security is enabled.");
        }
        if (clientId.isBlank()) {
            throw new IllegalStateException(
                    "cvchecker.security.client-id (COGNITO_CLIENT_ID) is required when security is enabled.");
        }
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuerUri).build();
        OAuth2TokenValidator<Jwt> withIssuer = JwtValidators.createDefaultWithIssuer(issuerUri);
        OAuth2TokenValidator<Jwt> audience = jwt -> {
            List<String> aud = jwt.getAudience();
            List<String> clientIdClaim = jwt.getClaimAsStringList("client_id");
            boolean matches = (aud != null && aud.contains(clientId))
                    || (clientIdClaim != null && clientIdClaim.contains(clientId));
            return matches
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                            "The token was not issued for this app client.", null));
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(withIssuer, audience));
        return decoder;
    }
}
