package com.openframe.api.service.access;

import com.openframe.featureflags.FeFeatureFlagService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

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

    /**
     * Named customers on a person, an invitation or a key. Off until scope is enforced everywhere (design doc #55,
     * decision 3 and phase 4), so nobody is shown a narrowing that does not hold yet.
     */
    public static final String CUSTOMER_SCOPE_FLAG = "roles-customer-scope";

    private final FeFeatureFlagService featureFlags;

    /** Whether roles below Admin may be offered and assigned in this tenant. */
    public boolean isEnabled() {
        return Boolean.TRUE.equals(featureFlags.getEffectiveFlags().get(FLAG));
    }

    /** Whether access may name customers instead of all of them; never without roles on. */
    public boolean isCustomerScopeEnabled() {
        Map<String, Boolean> flags = featureFlags.getEffectiveFlags();
        return Boolean.TRUE.equals(flags.get(FLAG)) && Boolean.TRUE.equals(flags.get(CUSTOMER_SCOPE_FLAG));
    }
}
