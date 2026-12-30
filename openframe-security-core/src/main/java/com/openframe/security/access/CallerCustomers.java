package com.openframe.security.access;

import com.openframe.core.access.SystemJob;
import lombok.experimental.UtilityClass;
import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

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

    /** Customers this thread's caller is allowed for the rest of one operation, on top of their scope (decision 7). */
    private static final ThreadLocal<Set<String>> GRANTED_FOR_THIS_CALL = ThreadLocal.withInitial(Set::of);

    /** The organization ids the current request is limited to; empty when it is not limited or in a system job. */
    public static Optional<Set<String>> restriction() {
        if (SystemJob.isRunning()) {
            return Optional.empty();
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof HasAccess hasAccess)) {
            return Optional.empty();
        }
        Set<String> granted = GRANTED_FOR_THIS_CALL.get();
        return restrictionOf(hasAccess.getAccess()).map(scope -> granted.isEmpty() ? scope : union(scope, granted));
    }

    /**
     * Refuses a caller limited to some customers, for a change to a tenant-wide setting every customer shares (a tag
     * definition, the OS update settings). Call it before any side effect. A plain {@link AccessDeniedException}: the
     * answer names no permission, so a client tells it from a missing role level.
     */
    public static void requireEveryCustomer() {
        if (restriction().isPresent()) {
            throw new AccessDeniedException("The tenant-wide setting is for people with every customer");
        }
    }

    /**
     * Runs {@code action} as a system job ({@link SystemJob}): without a customer limit, and allowed to touch
     * customer-scoped collections with no caller on the thread in {@code enforce}. For work no caller started, or a
     * step that must see every customer by design (a cache shared by every caller, a list replaced as a whole in
     * another system) and hands nothing back to a limited caller unfiltered.
     */
    public static <T> T asSystem(Supplier<T> action) {
        return SystemJob.call(action);
    }

    /** {@link #asSystem(Supplier)} for work without a result. */
    public static void asSystem(Runnable action) {
        SystemJob.run(action);
    }

    /** Whether the current thread has a caller whose access was resolved (a person, Mingo, an API key, a device). */
    public static boolean hasCaller() {
        return SecurityContextHolder.getContext().getAuthentication() instanceof HasAccess;
    }

    /**
     * Runs {@code action} with {@code organizationId} added to the current caller's customers, for the one write
     * that creates that customer (decision 7: a customer a person limited to some customers creates joins their
     * scope, so they can open what they made).
     */
    public static <T> T allowing(String organizationId, Supplier<T> action) {
        Set<String> before = GRANTED_FOR_THIS_CALL.get();
        GRANTED_FOR_THIS_CALL.set(union(before, Set.of(organizationId)));
        try {
            return action.get();
        } finally {
            GRANTED_FOR_THIS_CALL.set(before);
        }
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> all = new java.util.LinkedHashSet<>(first);
        all.addAll(second);
        return Set.copyOf(all);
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

    /**
     * As {@link #personId()}, but only for a person acting themselves or through Mingo: an API key limited to some
     * customers is the key's own scope, never its owner's (decision 7 widens a person's scope, not a key's).
     */
    public static Optional<String> limitedPersonId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof HasAccess hasAccess) || hasAccess.getAccess().type() == PrincipalType.API_KEY) {
            return Optional.empty();
        }
        return personId();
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
