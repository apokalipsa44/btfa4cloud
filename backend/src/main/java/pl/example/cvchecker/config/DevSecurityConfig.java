package pl.example.cvchecker.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Local/test security: every request is allowed and {@link pl.example.cvchecker.security.CurrentUser}
 * maps it to {@code dev-user}. Active only with {@code cvchecker.security.enabled=false}; production
 * uses {@link SecurityConfig}.
 */
@Configuration
@EnableWebSecurity
@ConditionalOnProperty(name = "cvchecker.security.enabled", havingValue = "false")
public class DevSecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
