package com.openframe.api.service.access;

import com.openframe.featureflags.FeFeatureFlagService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The {@code roles} frontend feature flag ({@code openframe.fe-feature-flag.roles}, or the tenant's override).
 * Off, only Owner and Admin are offered and nobody's access changes; on, roles below Admin can be assigned.
 * Turn it on only where every service runs {@code openframe.access.mode=enforce} (design doc #55, section 7).
 */
@Component
@RequiredArgsConstructor
public class RolesFeature {

    /** The flag's name, as the frontend reads it from {@code feFeatureFlags} and {@code /me}. */
    public static final String FLAG = "roles";

    private final FeFeatureFlagService featureFlags;

    /** Whether roles below Admin may be offered and assigned in this tenant. */
    public boolean isEnabled() {
        return Boolean.TRUE.equals(featureFlags.getEffectiveFlags().get(FLAG));
    }
}
