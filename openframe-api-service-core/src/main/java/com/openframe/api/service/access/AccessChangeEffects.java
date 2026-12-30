package com.openframe.api.service.access;

import com.openframe.access.AccessCacheInvalidation;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.LegacyRoleProjection;
import com.openframe.data.document.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * What every change of a person's role or customers does (design doc #55, sections 3 and 4): the legacy
 * {@code roles} rewritten to what the role stands for, the person's tokens revoked so none keeps a stale
 * {@code ADMIN}, and after the save their cached access evicted and their keys now wider than them disabled.
 */
@Component
@RequiredArgsConstructor
public class AccessChangeEffects {

    private final ObjectProvider<AccessCacheInvalidation> cacheInvalidation;
    private final ApiKeyAccessReconciler apiKeyAccessReconciler;

    /** Sets the assignment and the legacy roles, and revokes the person's tokens; the caller saves. */
    public void assign(User user, AccessAssignment assignment) {
        user.setAccess(assignment);
        user.setRoles(LegacyRoleProjection.rolesFor(assignment.getRoleId()));
        // Whole seconds, like the auth server: a token's iat has no finer precision.
        user.setTokensRevokedAt(Instant.now().truncatedTo(ChronoUnit.SECONDS));
    }

    /** After the save: evicts the person everywhere and disables their keys now wider than them. */
    public void saved(User user) {
        cacheInvalidation.ifAvailable(invalidation -> invalidation.userChanged(user.getTenantId(), user.getId()));
        apiKeyAccessReconciler.disableKeysWiderThanOwner(user.getTenantId(), user.getId());
    }
}
