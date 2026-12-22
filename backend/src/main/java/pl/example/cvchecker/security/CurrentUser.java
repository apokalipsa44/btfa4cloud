package pl.example.cvchecker.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import pl.example.cvchecker.api.error.ApiException;

/**
 * The authenticated user id for the current request.
 *
 * <p>With {@code cvchecker.security.enabled=true} (the default) the id is the Cognito {@code sub}
 * claim of the validated access token. With security disabled (local dev and tests) every request
 * belongs to {@link #DEV_USER}, so the app stays usable without a Cognito user pool.
 */
@Component
public class CurrentUser {

    /** The single local/test user when authentication is disabled. */
    public static final String DEV_USER = "dev-user";

    private final boolean securityEnabled;

    public CurrentUser(@Value("${cvchecker.security.enabled:true}") boolean securityEnabled) {
        this.securityEnabled = securityEnabled;
    }

    /** The current user id, or a 401 when authentication is enabled but missing. */
    public String id() {
        if (!securityEnabled) {
            return DEV_USER;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null && !subject.isBlank()) {
                return subject;
            }
        }
        throw new ApiException(401, "UNAUTHENTICATED", "Not signed in", "Sign in to continue.");
    }
}
