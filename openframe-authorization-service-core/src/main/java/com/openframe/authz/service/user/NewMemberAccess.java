package com.openframe.authz.service.user;

import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.access.AccessSettings;
import com.openframe.data.document.featureflags.FeFeatureFlags;
import com.openframe.data.repository.access.AccessSettingsRepository;
import com.openframe.data.repository.featureflags.FeFeatureFlagsRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.openframe.data.document.user.UserRole.ADMIN;

/**
 * The access SSO gives a person it creates in a tenant (first sign-in and join): the tenant's default preset
 * when the tenant has roles on, otherwise today's Admin. Reads the tenant by id, since the auth server has no
 * tenant-aware template. With roles off the default preset is never read; with them on, a failed read of it fails
 * the provisioning rather than falling back to Admin.
 */
@Slf4j
@Component
public class NewMemberAccess {

    /** The roles flag, as the api reads it: {@code openframe.fe-feature-flag.roles} or the tenant's override. */
    static final String ROLES_FLAG = "roles";

    private final FeFeatureFlagsRepository featureFlagsRepository;
    private final AccessSettingsRepository accessSettingsRepository;

    /** The configured default of the roles flag, before a tenant's override. */
    private final boolean rolesByDefault;

    public NewMemberAccess(FeFeatureFlagsRepository featureFlagsRepository,
                           AccessSettingsRepository accessSettingsRepository,
                           @Value("${openframe.fe-feature-flag.roles:false}") boolean rolesByDefault) {
        this.featureFlagsRepository = featureFlagsRepository;
        this.accessSettingsRepository = accessSettingsRepository;
        this.rolesByDefault = rolesByDefault;
    }

    /** What a person SSO creates in {@code tenantId} gets. */
    public MemberAccess forTenant(String tenantId) {
        if (!rolesEnabled(tenantId)) {
            return MemberAccess.legacy(List.of(ADMIN));
        }
        AccessPreset preset = accessSettingsRepository.findFirstByTenantId(tenantId)
                .map(AccessSettings::preset)
                .orElse(AccessPreset.DEFAULT);
        return MemberAccess.of(preset.assignment());
    }

    /**
     * The tenant's override, or the configured default. A failed read takes the configured default, as the api's
     * {@code FeFeatureFlagService} does, so with roles off a store hiccup never fails a sign-up that works today.
     */
    private boolean rolesEnabled(String tenantId) {
        try {
            return featureFlagsRepository.findFirstByTenantId(tenantId)
                    .map(FeFeatureFlags::getFlags)
                    .map(flags -> flags.getOrDefault(ROLES_FLAG, rolesByDefault))
                    .orElse(rolesByDefault);
        } catch (RuntimeException failure) {
            log.warn("Could not read the roles flag of tenant {}; using the configured default {}",
                    tenantId, rolesByDefault, failure);
            return rolesByDefault;
        }
    }
}
