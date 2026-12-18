package com.openframe.security.access;

import lombok.experimental.UtilityClass;
import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The customers the current request may touch, read from its resolved access (design doc #55, section 5). Only a
 * person, Mingo acting for a person, or an API key is limited, and only when the role's scope names customers; a
 * device, Fae, a system job and work without authentication are not. The access is on the authentication only in
 * {@code openframe.access.mode=enforce}, so with the mode off or shadow nothing is ever limited.
 */
@UtilityClass
public class CallerCustomers {

    /**
     * An organization id no customer has: the filter value for "none of them" where an empty filter list means
     * "every customer" (Pinot facets and logs).
     */
    public static final String NO_CUSTOMER = "__no_customer__";

    /** The organization ids the current request is limited to; empty when it is not limited. */
    public static Optional<Set<String>> restriction() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof HasAccess hasAccess)) {
            return Optional.empty();
        }
        return restrictionOf(hasAccess.getAccess());
    }

    /**
     * The user id of the person behind the current request when it is limited to some customers (a person, Mingo
     * for that person, or an API key acting as its owner); empty otherwise.
     */
    public static Optional<String> personId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (restriction().isEmpty() || authentication == null) {
            return Optional.empty();
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof AuthPrincipal authPrincipal) {
            return Optional.ofNullable(authPrincipal.getId());
        }
        if (principal instanceof Jwt jwt) {
            return Optional.ofNullable(AuthPrincipal.fromJwt(jwt).getId());
        }
        return Optional.empty();
    }

    /** The customers {@code access} is limited to; empty for every customer or a principal without a role. */
    public static Optional<Set<String>> restrictionOf(Access access) {
        if (!(access instanceof Access.WithRole withRole) || withRole.scope().all()) {
            return Optional.empty();
        }
        return Optional.of(withRole.scope().organizationIds());
    }

    /**
     * A customer filter, as a query that treats an empty or null list as "every customer" takes it, narrowed to the
     * current request's customers: unchanged when the request is not limited, the request's customers when the
     * filter names none, otherwise the ones it names inside them ({@link #NO_CUSTOMER} when none is left).
     */
    public static List<String> narrow(List<String> requested) {
        Optional<Set<String>> restriction = restriction();
        if (restriction.isEmpty()) {
            return requested;
        }
        Set<String> allowed = restriction.get();
        List<String> narrowed = requested == null || requested.isEmpty()
                ? allowed.stream().sorted().toList()
                : requested.stream().filter(allowed::contains).toList();
        return narrowed.isEmpty() ? List.of(NO_CUSTOMER) : narrowed;
    }
}
