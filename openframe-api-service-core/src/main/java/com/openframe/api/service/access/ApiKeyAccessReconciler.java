package com.openframe.api.service.access;

import com.openframe.access.AccessMapper;
import com.openframe.access.AccessRefusedException;
import com.openframe.audit.AuditRecorder;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.apikey.ApiKeyDisabledReason;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.user.User;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.API_KEY_DISABLE;

/**
 * Disables API keys that allow more than their owner now has (design doc #55, decision 14): after a person's
 * role or customers change, and after a role edit. A key that carries no role of its own follows its owner and
 * is never wider. A disabled key is never enabled again: the owner creates a new one. At request time the
 * resolver also refuses a key wider than its owner, as a backstop.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApiKeyAccessReconciler implements RoleChangeListener {

    private final ApiKeyRepository apiKeyRepository;
    private final UserRepository userRepository;
    private final StoredRoles storedRoles;
    private final AuditRecorder auditRecorder;

    /** Disables the person's keys that are now wider than their access; returns how many. */
    public int disableKeysWiderThanOwner(String tenantId, String userId) {
        List<ApiKey> keys = apiKeyRepository.findByTenantIdAndUserIdAndEnabledTrueAndAccessIsNotNull(tenantId, userId);
        if (keys.isEmpty()) {
            return 0;
        }
        return disableWiderOfOwner(tenantId, userId, keys);
    }

    /** After a role edit every key with a role of its own is checked against its owner. */
    @Override
    public void roleChanged(String tenantId, String roleId) {
        Map<String, List<ApiKey>> byOwner = apiKeyRepository.findByTenantIdAndEnabledTrueAndAccessIsNotNull(tenantId)
                .stream()
                .collect(Collectors.groupingBy(ApiKey::getUserId));
        byOwner.forEach((userId, keys) -> disableWiderOfOwner(tenantId, userId, keys));
    }

    /** Disables the keys wider than their owner; an owner of another tenant (bad data) touches nothing. */
    private int disableWiderOfOwner(String tenantId, String userId, List<ApiKey> keys) {
        return userRepository.findByTenantIdAndId(tenantId, userId)
                .map(owner -> disableWider(owner, keys))
                .orElse(0);
    }

    private int disableWider(User owner, List<ApiKey> keys) {
        Optional<Access.WithRole> ownerAccess = accessOf(owner);
        int disabled = 0;
        for (ApiKey key : keys) {
            boolean wider = ownerAccess.map(access -> !isWithin(key, access)).orElse(true);
            if (wider) {
                disable(key);
                disabled++;
            }
        }
        return disabled;
    }

    /** The owner's access; empty when they have none (not active), so every key of theirs is wider. */
    private Optional<Access.WithRole> accessOf(User owner) {
        try {
            return Optional.of(AccessMapper.forUser(PrincipalType.STAFF, owner, storedRoles));
        } catch (AccessRefusedException inactive) {
            return Optional.empty();
        }
    }

    /** Whether the key's own role and customers are inside the owner's; a key never holds the Owner role. */
    private boolean isWithin(ApiKey key, Access.WithRole owner) {
        String roleId = key.getAccess().getRoleId();
        String keyRoleId = BuiltInRole.OWNER.getId().equals(roleId) ? BuiltInRole.ADMIN.getId() : roleId;
        boolean locked = BuiltInRole.byId(keyRoleId).map(BuiltInRole::isLocked).orElse(false);
        CustomerScope scope = locked ? CustomerScope.allCustomers() : AccessMapper.scopeOf(key.getAccess().getScope());
        // the key's levels as the resolver gives them: a key limited to some customers holds no Monitoring (decision 2)
        AccessLevels levels = AccessMapper.withinScope(AccessMapper.levelsOf(key.getTenantId(), keyRoleId, storedRoles), scope);
        return levels.isWithin(owner.levels()) && scope.isWithin(owner.scope());
    }

    private void disable(ApiKey key) {
        key.setEnabled(false);
        key.setDisabledReason(ApiKeyDisabledReason.OWNER_ACCESS_REDUCED);
        key.setUpdatedAt(Instant.now());
        apiKeyRepository.save(key);
        log.info("Disabled API key {} of user {}: wider than the owner's new access", key.getKeyId(), key.getUserId());
        auditRecorder.record(AuditEntry.builder()
                .action(API_KEY_DISABLE)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(key.getKeyId())
                .targetName(key.getName())
                .reason(ApiKeyDisabledReason.OWNER_ACCESS_REDUCED.name())
                .build());
    }
}
