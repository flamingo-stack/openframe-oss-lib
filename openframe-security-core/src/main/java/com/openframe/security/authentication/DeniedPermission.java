package com.openframe.security.authentication;

import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import lombok.experimental.UtilityClass;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.authorization.ExpressionAuthorizationDecision;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The catalogue permission a refused check required, for the client to name it ({@code DEVICES_MANAGE}). Read from
 * the {@code @PreAuthorize} expression of {@code @RequiresPermission} and its kin: a single {@code hasAuthority} or
 * {@code hasAnyAuthority} call naming exactly one catalogue permission. A rule with no single permission (the grant
 * rules, a chat's access) names none. Only the permission's name ever leaves.
 */
@UtilityClass
public class DeniedPermission {

    /** {@code hasAuthority('X')} or {@code hasAnyAuthority('X', 'Y')}, and nothing else. */
    private static final Pattern AUTHORITY_CALL =
            Pattern.compile("^\\s*has(?:Any)?Authority\\(\\s*('[A-Z_]+'(?:\\s*,\\s*'[A-Z_]+')*)\\s*\\)\\s*$");

    private static final Pattern QUOTED = Pattern.compile("'([A-Z_]+)'");

    private static final Set<String> CATALOGUE = catalogue();

    /** The one catalogue permission the refusal required; empty when the check names none or several. */
    public static Optional<String> of(AccessDeniedException refusal) {
        if (!(refusal instanceof AuthorizationDeniedException denied)) {
            return Optional.empty();
        }
        AuthorizationResult result = denied.getAuthorizationResult();
        if (!(result instanceof ExpressionAuthorizationDecision decision) || decision.getExpression() == null) {
            return Optional.empty();
        }
        return ofExpression(decision.getExpression().getExpressionString());
    }

    /** As {@link #of}, from the expression's text. */
    static Optional<String> ofExpression(String expression) {
        Matcher call = expression == null ? null : AUTHORITY_CALL.matcher(expression);
        if (call == null || !call.matches()) {
            return Optional.empty();
        }
        Matcher quoted = QUOTED.matcher(call.group(1));
        List<String> named = quoted.results().map(match -> match.group(1)).filter(CATALOGUE::contains).toList();
        return named.size() == 1 ? Optional.of(named.getFirst()) : Optional.empty();
    }

    private static Set<String> catalogue() {
        return Arrays.stream(Area.values())
                .flatMap(area -> EnumSet.of(Level.VIEW, Level.MANAGE).stream()
                        .filter(area::canSet)
                        .map(area::permission))
                .collect(Collectors.toUnmodifiableSet());
    }
}
