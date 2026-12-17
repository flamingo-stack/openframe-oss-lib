package com.openframe.api.service.access;

import com.openframe.api.exception.RoleConflictException;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.access.AccessSettings;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.repository.access.AccessSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.CustomerScope;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.ACCESS_DEFAULT_CHANGE;
import static com.openframe.data.document.audit.AuditTargetType.TENANT;

/**
 * The tenant's default access for new people: invitations sent without a role, SSO first sign-in and SSO join.
 * One of four presets, Technician with every customer unless an Admin picks another (design doc #55, section 3).
 */
@Service
@RequiredArgsConstructor
public class AccessSettingsService {

    private final AccessSettingsRepository accessSettingsRepository;
    private final TenantIdProvider tenantIdProvider;
    private final RolesFeature rolesFeature;
    private final AuditedMethodRunner auditedMethodRunner;

    /** The preset the tenant chose, or the default. */
    public AccessPreset defaultPreset() {
        return accessSettingsRepository.findFirstByTenantId(tenantIdProvider.getTenantId())
                .map(AccessSettings::preset)
                .orElse(AccessPreset.DEFAULT);
    }

    /** Whether new people get the tenant's preset; false while roles are off, when they get today's Admin. */
    public boolean appliesDefault() {
        return rolesFeature.isEnabled();
    }

    /** The role and customers the tenant's preset gives; what new people get when {@link #appliesDefault()}. */
    public MemberAssignment defaultAssignment() {
        return MemberAssignment.of(defaultPreset().assignment(), null);
    }

    /**
     * Sets the tenant's default.
     *
     * @throws RoleConflictException when roles are off, or the preset names customers while scope is off
     */
    public AccessPreset setDefaultPreset(AccessPreset preset, String actorUserId) {
        if (!rolesFeature.isEnabled()) {
            throw RoleConflictException.notEnabled();
        }
        boolean namesCustomers = !preset.isAllCustomers();
        if (namesCustomers && !rolesFeature.isCustomerScopeEnabled()) {
            throw RoleConflictException.customerScopeNotEnabled();
        }
        String tenantId = tenantIdProvider.getTenantId();
        AccessSettings settings = accessSettingsRepository.findFirstByTenantId(tenantId)
                .orElseGet(() -> AccessSettings.builder().tenantId(tenantId).build());
        AccessPreset before = settings.preset();
        AuditCall auditCall = AuditCall.of(ACCESS_DEFAULT_CHANGE, TENANT, tenantId, Map.of())
                .withCompare(false)
                .withChangesFromResult(_ -> presetChange(before, preset));
        return auditedMethodRunner.run(auditCall, () -> save(settings, preset, actorUserId));
    }

    /** The scope a preset gives; every customer unless it names none. */
    public static CustomerScope scopeOf(AccessPreset preset) {
        return MemberAssignment.of(preset.assignment(), null).scope();
    }

    /** The audit change of a new default; none when it stays the same. */
    private static Map<String, AuditChange> presetChange(AccessPreset before, AccessPreset after) {
        if (before == after) {
            return Map.of();
        }
        return Map.of("defaultPreset", new AuditChange(before.name(), after.name()));
    }

    private AccessPreset save(AccessSettings settings, AccessPreset preset, String actorUserId) {
        settings.setDefaultPreset(preset.name());
        settings.setUpdatedBy(actorUserId);
        try {
            return accessSettingsRepository.save(settings).preset();
        } catch (OptimisticLockingFailureException stale) {
            throw RoleConflictException.versionConflict();
        }
    }
}
