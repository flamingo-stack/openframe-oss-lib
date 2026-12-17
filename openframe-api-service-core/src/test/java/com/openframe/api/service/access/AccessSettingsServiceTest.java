package com.openframe.api.service.access;

import com.openframe.api.exception.RoleConflictException;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.ErrorCode;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.access.AccessSettings;
import com.openframe.data.repository.access.AccessSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The tenant's default for new people: Technician with every customer, one of four presets. */
class AccessSettingsServiceTest {

    private static final String TENANT = "tenant-1";

    private final AccessSettingsRepository repository = mock(AccessSettingsRepository.class);
    private final TenantIdProvider tenantIdProvider = mock(TenantIdProvider.class);
    private final RolesFeature rolesFeature = mock(RolesFeature.class);
    private final AccessSettingsService service = new AccessSettingsService(repository, tenantIdProvider, rolesFeature,
            mock(AuditedMethodRunner.class, CALLS_REAL_METHODS));

    @BeforeEach
    void setUp() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(rolesFeature.isEnabled()).thenReturn(true);
        when(repository.save(any(AccessSettings.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void noSettings_technicianWithEveryCustomer() {
        assertThat(service.defaultPreset()).isEqualTo(AccessPreset.TECHNICIAN_ALL_CUSTOMERS);
        assertThat(service.defaultAssignment()).get().satisfies(assignment -> {
            assertThat(assignment.roleId()).isEqualTo("TECHNICIAN");
            assertThat(assignment.scope().all()).isTrue();
        });
    }

    @Test
    void rolesOff_noAssignment_soNewPeopleGetTodaysAdmin() {
        when(rolesFeature.isEnabled()).thenReturn(false);

        assertThat(service.defaultAssignment()).isEmpty();
    }

    @Test
    void storedPreset_used_unknownNameFallsBackToTheDefault() {
        when(repository.findFirstByTenantId(TENANT)).thenReturn(Optional.of(
                AccessSettings.builder().tenantId(TENANT).defaultPreset("READ_ONLY_ALL_CUSTOMERS").build()));
        assertThat(service.defaultPreset()).isEqualTo(AccessPreset.READ_ONLY_ALL_CUSTOMERS);

        when(repository.findFirstByTenantId(TENANT)).thenReturn(Optional.of(
                AccessSettings.builder().tenantId(TENANT).defaultPreset("FROM_A_NEWER_LIB").build()));
        assertThat(service.defaultPreset()).isEqualTo(AccessPreset.DEFAULT);
    }

    @Test
    void setDefault_storedForTheTenantWithTheActor() {
        AccessPreset saved = service.setDefaultPreset(AccessPreset.ADMIN_ALL_CUSTOMERS, "u1");

        ArgumentCaptor<AccessSettings> settings = ArgumentCaptor.forClass(AccessSettings.class);
        verify(repository).save(settings.capture());
        assertThat(saved).isEqualTo(AccessPreset.ADMIN_ALL_CUSTOMERS);
        assertThat(settings.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(settings.getValue().getDefaultPreset()).isEqualTo("ADMIN_ALL_CUSTOMERS");
        assertThat(settings.getValue().getUpdatedBy()).isEqualTo("u1");
    }

    @Test
    void setDefault_noCustomersWhileScopeOff_refused() {
        RoleConflictException refused = catchThrowableOfType(RoleConflictException.class,
                () -> service.setDefaultPreset(AccessPreset.TECHNICIAN_NO_CUSTOMERS, "u1"));

        assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.CUSTOMER_SCOPE_NOT_ENABLED);
        verify(repository, never()).save(any());
    }

    @Test
    void setDefault_rolesOff_refused() {
        when(rolesFeature.isEnabled()).thenReturn(false);

        RoleConflictException refused = catchThrowableOfType(RoleConflictException.class,
                () -> service.setDefaultPreset(AccessPreset.ADMIN_ALL_CUSTOMERS, "u1"));

        assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.ROLES_NOT_ENABLED);
    }

    @Test
    void presets_noCustomersMeansNone() {
        assertThat(AccessSettingsService.scopeOf(AccessPreset.TECHNICIAN_NO_CUSTOMERS).all()).isFalse();
        assertThat(AccessSettingsService.scopeOf(AccessPreset.TECHNICIAN_NO_CUSTOMERS).organizationIds()).isEmpty();
        assertThat(AccessPreset.ADMIN_ALL_CUSTOMERS.legacyRoles()).extracting(Enum::name).containsExactly("ADMIN");
        assertThat(AccessPreset.TECHNICIAN_ALL_CUSTOMERS.legacyRoles()).isEmpty();
    }
}
