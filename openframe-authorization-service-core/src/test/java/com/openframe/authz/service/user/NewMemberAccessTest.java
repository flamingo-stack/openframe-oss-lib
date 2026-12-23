package com.openframe.authz.service.user;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.AccessSettings;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.featureflags.FeFeatureFlags;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.repository.access.AccessSettingsRepository;
import com.openframe.data.repository.featureflags.FeFeatureFlagsRepository;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** What SSO gives a person it creates: today's Admin while roles are off, the tenant's default once on. */
class NewMemberAccessTest {

    private static final String TENANT = "tenant-1";

    private final FeFeatureFlagsRepository flags = mock(FeFeatureFlagsRepository.class);
    private final AccessSettingsRepository settings = mock(AccessSettingsRepository.class);

    @Test
    void rolesOff_todaysAdmin_noAssignment_defaultPresetNeverRead() {
        MemberAccess access = new NewMemberAccess(flags, settings, false).forTenant(TENANT);

        assertThat(access.roles()).containsExactly(UserRole.ADMIN);
        assertThat(access.access()).isNull();
        verifyNoInteractions(settings);
    }

    @Test
    void rolesOff_flagReadFails_stillTodaysAdmin() {
        when(flags.findFirstByTenantId(TENANT)).thenThrow(new IllegalStateException("mongo down"));

        MemberAccess access = new NewMemberAccess(flags, settings, false).forTenant(TENANT);

        assertThat(access).isEqualTo(MemberAccess.legacy(List.of(UserRole.ADMIN)));
        verifyNoInteractions(settings);
    }

    @Test
    void rolesOffByTenantOverride_defaultPresetNeverRead() {
        when(flags.findFirstByTenantId(TENANT)).thenReturn(Optional.of(flagsOf(false)));

        assertThat(new NewMemberAccess(flags, settings, true).forTenant(TENANT).access()).isNull();
        verifyNoInteractions(settings);
    }

    @Test
    void rolesOnByConfig_technicianWithEveryCustomer_noLegacyAdmin() {
        MemberAccess access = new NewMemberAccess(flags, settings, true).forTenant(TENANT);

        assertThat(access.roles()).isEmpty();
        assertThat(access.access().getRoleId()).isEqualTo("TECHNICIAN");
        assertThat(access.access().getScope().getType()).isEqualTo(ScopeType.ALL);
    }

    @Test
    void tenantOverride_winsOverTheConfig() {
        when(flags.findFirstByTenantId(TENANT)).thenReturn(Optional.of(flagsOf(false)));

        assertThat(new NewMemberAccess(flags, settings, true).forTenant(TENANT).access()).isNull();

        when(flags.findFirstByTenantId(TENANT)).thenReturn(Optional.of(flagsOf(true)));

        assertThat(new NewMemberAccess(flags, settings, false).forTenant(TENANT).access()).isNotNull();
    }

    @Test
    void tenantPreset_used() {
        when(settings.findFirstByTenantId(TENANT)).thenReturn(Optional.of(AccessSettings.builder().tenantId(TENANT)
                .defaultPreset("ADMIN_ALL_CUSTOMERS").build()));

        MemberAccess access = new NewMemberAccess(flags, settings, true).forTenant(TENANT);

        assertThat(access.roles()).containsExactly(UserRole.ADMIN);
        assertThat(access.access().getRoleId()).isEqualTo("ADMIN");
    }

    @Test
    void rolesOn_presetReadFails_failsTheProvisioningInsteadOfFallingBackToAdmin() {
        when(flags.findFirstByTenantId(TENANT)).thenReturn(Optional.of(flagsOf(true)));
        when(settings.findFirstByTenantId(TENANT)).thenThrow(new IllegalStateException("mongo down"));

        assertThatThrownBy(() -> new NewMemberAccess(flags, settings, false).forTenant(TENANT))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invitationAccess_assignmentWinsOverRoles() {
        Invitation legacy = Invitation.builder().roles(List.of(UserRole.ADMIN)).build();
        Invitation technician = Invitation.builder().roles(List.of(UserRole.ADMIN)).access(AccessAssignment.builder()
                .roleId("TECHNICIAN").scope(ScopeAssignment.allCustomers()).build()).build();

        assertThat(MemberAccess.of(legacy)).isEqualTo(MemberAccess.legacy(List.of(UserRole.ADMIN)));
        assertThat(MemberAccess.of(technician).roles()).isEmpty();
        assertThat(MemberAccess.of(technician).access().getRoleId()).isEqualTo("TECHNICIAN");
    }

    private static FeFeatureFlags flagsOf(boolean roles) {
        Map<String, Boolean> map = new HashMap<>();
        map.put(NewMemberAccess.ROLES_FLAG, roles);
        return FeFeatureFlags.builder().tenantId(TENANT).flags(map).build();
    }
}
