package com.openframe.authz.service.user;

import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.access.AccessSettings;
import com.openframe.data.document.featureflags.FeFeatureFlags;
import com.openframe.data.repository.access.AccessSettingsRepository;
import com.openframe.data.repository.featureflags.FeFeatureFlagsRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.openframe.data.document.user.UserRole.ADMIN;

/**
 * The access SSO gives a person it creates in a tenant (first sign-in and join): the tenant's default preset
 * when the tenant has roles on, otherwise today's Admin. Reads the tenant by id, since the auth server has no
 * tenant-aware template; a failed read fails the provisioning rather than falling back to Admin.
 */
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

    private boolean rolesEnabled(String tenantId) {
        return featureFlagsRepository.findFirstByTenantId(tenantId)
                .map(FeFeatureFlags::getFlags)
                .map(flags -> flags.getOrDefault(ROLES_FLAG, rolesByDefault))
                .orElse(rolesByDefault);
    }
}
