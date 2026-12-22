package com.openframe.api.service.access;

import com.openframe.audit.AuditRecorder;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.apikey.ApiKeyDisabledReason;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Decision 14: a key wider than its owner's new access is disabled; one inside it, or without a role, is kept. */
class ApiKeyAccessReconcilerTest {

    private static final String TENANT = "tenant-1";

    private final ApiKeyRepository apiKeyRepository = mock(ApiKeyRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final AuditRecorder auditRecorder = mock(AuditRecorder.class);
    private final ApiKeyAccessReconciler reconciler = new ApiKeyAccessReconciler(apiKeyRepository, userRepository,
            new StoredRoles(roleRepository), auditRecorder);

    @Test
    void ownerNowTechnician_adminKeyDisabled_technicianKeyKept() {
        owner(technician());
        ApiKey adminKey = key("k-admin", "ADMIN", ScopeAssignment.allCustomers());
        ApiKey technicianKey = key("k-tech", "TECHNICIAN", ScopeAssignment.allCustomers());
        when(apiKeyRepository.findByTenantIdAndUserIdAndEnabledTrueAndAccessIsNotNull(TENANT, "u1"))
                .thenReturn(List.of(adminKey, technicianKey));

        int disabled = reconciler.disableKeysWiderThanOwner(TENANT, "u1");

        assertThat(disabled).isEqualTo(1);
        assertThat(adminKey.isEnabled()).isFalse();
        assertThat(adminKey.getDisabledReason()).isEqualTo(ApiKeyDisabledReason.OWNER_ACCESS_REDUCED);
        assertThat(technicianKey.isEnabled()).isTrue();
        verify(apiKeyRepository).save(adminKey);
        verify(apiKeyRepository, never()).save(technicianKey);
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).record(entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo(AuditAction.API_KEY_DISABLE);
        assertThat(entry.getValue().getTargetId()).isEqualTo("k-admin");
        assertThat(entry.getValue().getReason()).isEqualTo("OWNER_ACCESS_REDUCED");
    }

    @Test
    void ownerNowScopedToOneCustomer_keyWithAllCustomersDisabled_keyWithThatCustomerKept() {
        User owner = technician();
        owner.getAccess().setScope(ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS)
                .organizationIds(List.of("org-1")).build());
        owner(owner);
        ApiKey everywhere = key("k-all", "TECHNICIAN", ScopeAssignment.allCustomers());
        ApiKey oneCustomer = key("k-one", "TECHNICIAN", ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS)
                .organizationIds(List.of("org-1")).build());
        when(apiKeyRepository.findByTenantIdAndUserIdAndEnabledTrueAndAccessIsNotNull(TENANT, "u1"))
                .thenReturn(List.of(everywhere, oneCustomer));

        reconciler.disableKeysWiderThanOwner(TENANT, "u1");

        assertThat(everywhere.isEnabled()).isFalse();
        assertThat(oneCustomer.isEnabled()).isTrue();
    }

    @Test
    void ownerStillAdmin_ownerRoleOnAKeyReadsAsAdmin_kept() {
        owner(User.builder().id("u1").tenantId(TENANT).status(UserStatus.ACTIVE).roles(List.of(UserRole.ADMIN))
                .build());
        ApiKey key = key("k-owner", "OWNER", ScopeAssignment.allCustomers());
        when(apiKeyRepository.findByTenantIdAndUserIdAndEnabledTrueAndAccessIsNotNull(TENANT, "u1"))
                .thenReturn(List.of(key));

        assertThat(reconciler.disableKeysWiderThanOwner(TENANT, "u1")).isZero();
        assertThat(key.isEnabled()).isTrue();
    }

    @Test
    void ownerNoLongerActive_everyKeyWithARoleDisabled() {
        User owner = technician();
        owner.setStatus(UserStatus.DELETED);
        owner(owner);
        ApiKey key = key("k-tech", "TECHNICIAN", ScopeAssignment.allCustomers());
        when(apiKeyRepository.findByTenantIdAndUserIdAndEnabledTrueAndAccessIsNotNull(TENANT, "u1"))
                .thenReturn(List.of(key));

        assertThat(reconciler.disableKeysWiderThanOwner(TENANT, "u1")).isEqualTo(1);
    }

    @Test
    void ownerInAnotherTenant_nothingTouched() {
        User owner = technician();
        owner.setTenantId("tenant-2");
        owner(owner);
        when(apiKeyRepository.findByTenantIdAndUserIdAndEnabledTrueAndAccessIsNotNull(TENANT, "u1"))
                .thenReturn(List.of(key("k-admin", "ADMIN", ScopeAssignment.allCustomers())));

        assertThat(reconciler.disableKeysWiderThanOwner(TENANT, "u1")).isZero();
        verify(apiKeyRepository, never()).save(any());
    }

    @Test
    void roleEdit_customRoleOnAKeyRaisedAboveItsOwner_disabled() {
        owner(technician());
        Role helpdesk = Role.builder().id("r1").tenantId(TENANT).name("Helpdesk")
                .levels(new LinkedHashMap<>(Map.of("BILLING", "MANAGE"))).build();
        when(roleRepository.findByTenantIdAndId(TENANT, "r1")).thenReturn(Optional.of(helpdesk));
        ApiKey key = key("k-r1", "r1", ScopeAssignment.allCustomers());
        when(apiKeyRepository.findByTenantIdAndEnabledTrueAndAccessIsNotNull(TENANT)).thenReturn(List.of(key));

        reconciler.roleChanged(TENANT, "r1");

        assertThat(key.isEnabled()).isFalse();
        assertThat(key.getDisabledReason()).isEqualTo(ApiKeyDisabledReason.OWNER_ACCESS_REDUCED);
    }

    private static User technician() {
        return User.builder().id("u1").tenantId(TENANT).status(UserStatus.ACTIVE).roles(List.of())
                .access(AccessAssignment.builder().roleId("TECHNICIAN").scope(ScopeAssignment.allCustomers()).build())
                .build();
    }

    private void owner(User owner) {
        when(userRepository.findByTenantIdAndId(owner.getTenantId(), "u1")).thenReturn(Optional.of(owner));
        when(userRepository.findById("u1")).thenReturn(Optional.of(owner));
    }

    private static ApiKey key(String id, String roleId, ScopeAssignment scope) {
        return ApiKey.builder().keyId(id).tenantId(TENANT).userId("u1").name(id).enabled(true)
                .access(AccessAssignment.builder().roleId(roleId).scope(scope).build()).build();
    }
}
