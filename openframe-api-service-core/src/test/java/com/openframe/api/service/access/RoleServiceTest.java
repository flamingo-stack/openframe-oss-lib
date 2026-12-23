package com.openframe.api.service.access;

import com.openframe.access.AccessCacheInvalidation;
import com.openframe.api.dto.access.CreateRoleCommand;
import com.openframe.api.dto.access.RoleHolders;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.dto.access.UpdateRoleCommand;
import com.openframe.api.exception.LevelDependencyException;
import com.openframe.api.exception.RoleConflictException;
import com.openframe.api.exception.RoleNotFoundException;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.access.Role;
import com.openframe.data.repository.access.RoleHolderCount;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.InvitationRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.Level;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The roles of a tenant: what is listed, created, edited and deleted, and what is refused. */
class RoleServiceTest {

    private static final String TENANT = "tenant-1";
    private static final String CUSTOM_ID = "65a000000000000000000001";

    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final InvitationRepository invitationRepository = mock(InvitationRepository.class);
    private final ApiKeyRepository apiKeyRepository = mock(ApiKeyRepository.class);
    private final TenantIdProvider tenantIdProvider = mock(TenantIdProvider.class);
    private final RolesFeature rolesFeature = mock(RolesFeature.class);
    private final AccessCacheInvalidation invalidation = mock(AccessCacheInvalidation.class);
    private final RoleChangeListener listener = mock(RoleChangeListener.class);

    private RoleService service;

    @BeforeEach
    void setUp() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(rolesFeature.isEnabled()).thenReturn(true);
        when(roleRepository.save(any(Role.class))).thenAnswer(invocation -> {
            Role role = invocation.getArgument(0);
            if (role.getId() == null) {
                role.setId(CUSTOM_ID);
            }
            role.setVersion(role.getVersion() == null ? 0L : role.getVersion() + 1);
            return role;
        });
        service = new RoleService(roleRepository, userRepository, invitationRepository, apiKeyRepository,
                new StoredRoles(roleRepository), tenantIdProvider, rolesFeature,
                mock(AuditedMethodRunner.class, CALLS_REAL_METHODS), provider(invalidation), provider(listener));
    }

    @Nested
    class Listing {

        @Test
        void rolesOff_onlyOwnerAndAdmin() {
            when(rolesFeature.isEnabled()).thenReturn(false);

            List<RoleView> roles = service.listRoles();

            assertThat(roles).extracting(RoleView::id).containsExactly("OWNER", "ADMIN");
            verify(roleRepository, never()).findByTenantIdOrderByNameAsc(anyString());
        }

        @Test
        void rolesOn_builtInsThenCustomRoles_overridesNotListedTwice() {
            when(roleRepository.findByTenantIdOrderByNameAsc(TENANT)).thenReturn(List.of(
                    custom("Helpdesk", Map.of("TICKETS", "MANAGE")),
                    override(BuiltInRole.TECHNICIAN, Map.of("BILLING", "VIEW"))));

            List<RoleView> roles = service.listRoles();

            assertThat(roles).extracting(RoleView::id)
                    .containsExactly("OWNER", "ADMIN", "TECHNICIAN", "READ_ONLY", CUSTOM_ID);
            assertThat(roles.get(4).levels().level(Area.TICKETS)).isEqualTo(Level.MANAGE);
        }

        @Test
        void editedTechnician_showsTheEditsOverTheTemplate() {
            when(roleRepository.findByTenantIdAndOverrides(TENANT, "TECHNICIAN")).thenReturn(Optional.of(
                    override(BuiltInRole.TECHNICIAN, Map.of("BILLING", "VIEW", "DEVICES", "VIEW"))));

            RoleView technician = service.requireRole("TECHNICIAN");

            assertThat(technician.levels().level(Area.BILLING)).isEqualTo(Level.VIEW);
            assertThat(technician.levels().level(Area.DEVICES)).isEqualTo(Level.VIEW);
            assertThat(technician.levels().level(Area.TICKETS)).isEqualTo(Level.MANAGE);
            assertThat(technician.version()).isEqualTo(3L);
        }

        @Test
        void technicianWhileRolesOff_notFound() {
            when(rolesFeature.isEnabled()).thenReturn(false);

            assertThat(catchThrowableOfType(RoleNotFoundException.class, () -> service.requireRole("TECHNICIAN")))
                    .isNotNull();
            assertThat(service.requireRole("ADMIN").name()).isEqualTo("Admin");
        }

        @Test
        void overrideDocumentId_isNoCustomRole() {
            Role override = override(BuiltInRole.TECHNICIAN, Map.of());
            when(roleRepository.findByTenantIdAndId(TENANT, override.getId())).thenReturn(Optional.of(override));

            assertThat(catchThrowableOfType(RoleNotFoundException.class, () -> service.requireRole(override.getId())))
                    .isNotNull();
        }

        @Test
        void holders_countsActivePeoplePendingInvitationsAndKeys() {
            when(userRepository.countHoldersByRole(TENANT, List.of(CUSTOM_ID, "r2"), "ACTIVE"))
                    .thenReturn(List.of(new RoleHolderCount(CUSTOM_ID, 2)));
            when(invitationRepository.countHoldersByRole(TENANT, List.of(CUSTOM_ID, "r2"), "PENDING"))
                    .thenReturn(List.of(new RoleHolderCount(CUSTOM_ID, 1)));
            when(apiKeyRepository.countHoldersByRole(TENANT, List.of(CUSTOM_ID, "r2")))
                    .thenReturn(List.of(new RoleHolderCount(CUSTOM_ID, 3), new RoleHolderCount("r2", 4)));

            assertThat(service.holdersOf(List.of(CUSTOM_ID, "r2"))).isEqualTo(Map.of(
                    CUSTOM_ID, new RoleHolders(2, 1, 3), "r2", new RoleHolders(0, 0, 4)));
        }
    }

    @Nested
    class Creating {

        @Test
        void validRole_storedWithEveryAreaAndTemplate() {
            AccessLevels levels = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW, Area.SCRIPT_RUNS, Level.MANAGE));

            RoleView created = service.createRole(command("  Helpdesk ", "TECHNICIAN", levels));

            ArgumentCaptor<Role> saved = ArgumentCaptor.forClass(Role.class);
            verify(roleRepository).save(saved.capture());
            assertThat(saved.getValue().getTenantId()).isEqualTo(TENANT);
            assertThat(saved.getValue().getName()).isEqualTo("Helpdesk");
            assertThat(saved.getValue().getTemplate()).isEqualTo("TECHNICIAN");
            assertThat(saved.getValue().getOverrides()).isNull();
            assertThat(saved.getValue().getLevels()).hasSize(Area.values().length)
                    .containsEntry("SCRIPT_RUNS", "MANAGE").containsEntry("BILLING", "NONE");
            assertThat(created.id()).isEqualTo(CUSTOM_ID);
            assertThat(created.levels()).isEqualTo(levels);
            assertThat(created.builtIn()).isFalse();
        }

        @Test
        void noLevels_takesTheTemplates() {
            RoleView created = service.createRole(command("Viewer", "READ_ONLY", null));

            assertThat(created.levels()).isEqualTo(BuiltInRole.READ_ONLY.getTemplateLevels());
        }

        @Test
        void rolesOff_refused() {
            when(rolesFeature.isEnabled()).thenReturn(false);

            assertCode(() -> service.createRole(command("Helpdesk", null, AccessLevels.none())),
                    ErrorCode.ROLES_NOT_ENABLED);
            verify(roleRepository, never()).save(any());
        }

        @Test
        void builtInName_anyCase_refused() {
            assertCode(() -> service.createRole(command("read-ONLY", null, AccessLevels.none())),
                    ErrorCode.ROLE_NAME_TAKEN);
        }

        @Test
        void takenName_refused() {
            when(roleRepository.existsByTenantIdAndName(TENANT, "Helpdesk")).thenReturn(true);

            assertCode(() -> service.createRole(command("Helpdesk", null, AccessLevels.none())),
                    ErrorCode.ROLE_NAME_TAKEN);
        }

        @Test
        void nameTakenInARace_refusedAsTaken() {
            when(roleRepository.save(any(Role.class))).thenThrow(new DuplicateKeyException("tenant_name"));

            assertCode(() -> service.createRole(command("Helpdesk", null, AccessLevels.none())),
                    ErrorCode.ROLE_NAME_TAKEN);
        }

        @Test
        void fiftyCustomRoles_refused() {
            when(roleRepository.countByTenantIdAndOverridesIsNull(TENANT)).thenReturn(50L);

            assertCode(() -> service.createRole(command("Helpdesk", null, AccessLevels.none())),
                    ErrorCode.ROLE_LIMIT);
        }

        @Test
        void fortyNineCustomRoles_allowed() {
            when(roleRepository.countByTenantIdAndOverridesIsNull(TENANT)).thenReturn(49L);

            assertThat(service.createRole(command("Helpdesk", null, AccessLevels.none())).id()).isEqualTo(CUSTOM_ID);
        }

        @Test
        void unmetDependency_refusedWithTheDependency() {
            AccessLevels levels = AccessLevels.of(Map.of(Area.UNATTENDED_ACCESS, Level.MANAGE));

            LevelDependencyException refused = catchThrowableOfType(LevelDependencyException.class,
                    () -> service.createRole(command("Helpdesk", null, levels)));

            assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.LEVEL_DEPENDENCY);
            assertThat(refused.getUnmet()).singleElement()
                    .satisfies(dependency -> assertThat(dependency.requiredArea()).isEqualTo(Area.REMOTE_SESSIONS));
        }

        @Test
        void ownerAsTemplate_refusedAsAValidationError() {
            ValidationException refused = catchThrowableOfType(ValidationException.class,
                    () -> service.createRole(command("Boss", "OWNER", AccessLevels.none())));

            assertThat(refused).hasMessageContaining("template");
            assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        }

        @Test
        void blankName_refusedAsAValidationError() {
            ValidationException refused = catchThrowableOfType(ValidationException.class,
                    () -> service.createRole(command("  ", null, AccessLevels.none())));

            assertThat(refused).hasMessageContaining("needs a name");
            assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        }
    }

    @Nested
    class Updating {

        @Test
        void firstEditOfTechnician_storesTheOverride_andEvictsTheTenant() {
            AccessLevels levels = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW));

            RoleView updated = service.updateRole(UpdateRoleCommand.builder().id("TECHNICIAN").levels(levels).build());

            ArgumentCaptor<Role> saved = ArgumentCaptor.forClass(Role.class);
            verify(roleRepository).save(saved.capture());
            assertThat(saved.getValue().getOverrides()).isEqualTo("TECHNICIAN");
            assertThat(saved.getValue().getName()).isEqualTo("Technician");
            assertThat(saved.getValue().getLevels()).hasSize(Area.values().length)
                    .containsEntry("TICKETS", "NONE").containsEntry("DEVICES", "VIEW");
            assertThat(updated.id()).isEqualTo("TECHNICIAN");
            verify(invalidation).tenantChanged(TENANT);
            verify(listener).roleChanged(TENANT, "TECHNICIAN");
        }

        @Test
        void technicianEditedBefore_needsItsVersion() {
            when(roleRepository.findByTenantIdAndOverrides(TENANT, "TECHNICIAN"))
                    .thenReturn(Optional.of(override(BuiltInRole.TECHNICIAN, Map.of())));

            assertCode(() -> service.updateRole(UpdateRoleCommand.builder().id("TECHNICIAN")
                    .levels(AccessLevels.none()).build()), ErrorCode.VERSION_CONFLICT);
            verify(invalidation, never()).tenantChanged(anyString());
        }

        @Test
        void builtInRename_refused() {
            assertCode(() -> service.updateRole(UpdateRoleCommand.builder().id("READ_ONLY").name("Viewer").build()),
                    ErrorCode.ROLE_LOCKED);
        }

        @Test
        void ownerOrAdmin_locked() {
            for (String locked : List.of("OWNER", "ADMIN")) {
                assertCode(() -> service.updateRole(UpdateRoleCommand.builder().id(locked)
                        .levels(AccessLevels.none()).build()), ErrorCode.ROLE_LOCKED);
            }
            verify(roleRepository, never()).save(any());
        }

        @Test
        void customRole_renamedAndLevelsChanged() {
            Role stored = custom("Helpdesk", Map.of("TICKETS", "MANAGE"));
            when(roleRepository.findByTenantIdAndId(TENANT, CUSTOM_ID)).thenReturn(Optional.of(stored));

            RoleView updated = service.updateRole(UpdateRoleCommand.builder().id(CUSTOM_ID).version(3L)
                    .name("Service desk").levels(AccessLevels.of(Map.of(Area.TICKETS, Level.VIEW))).build());

            assertThat(updated.name()).isEqualTo("Service desk");
            assertThat(updated.levels().level(Area.TICKETS)).isEqualTo(Level.VIEW);
            assertThat(updated.version()).isEqualTo(4L);
            verify(invalidation).tenantChanged(TENANT);
        }

        @Test
        void customRole_staleVersion_refused() {
            when(roleRepository.findByTenantIdAndId(TENANT, CUSTOM_ID))
                    .thenReturn(Optional.of(custom("Helpdesk", Map.of())));

            assertCode(() -> service.updateRole(UpdateRoleCommand.builder().id(CUSTOM_ID).version(2L)
                    .name("Other").build()), ErrorCode.VERSION_CONFLICT);
        }

        @Test
        void customRole_lostRaceOnSave_refusedAsVersionConflict() {
            when(roleRepository.findByTenantIdAndId(TENANT, CUSTOM_ID))
                    .thenReturn(Optional.of(custom("Helpdesk", Map.of())));
            when(roleRepository.save(any(Role.class))).thenThrow(new OptimisticLockingFailureException("stale"));

            assertCode(() -> service.updateRole(UpdateRoleCommand.builder().id(CUSTOM_ID).version(3L)
                    .description("x").build()), ErrorCode.VERSION_CONFLICT);
        }

        @Test
        void unknownRole_notFound() {
            assertThat(catchThrowableOfType(RoleNotFoundException.class, () -> service.updateRole(
                    UpdateRoleCommand.builder().id(CUSTOM_ID).build()))).isNotNull();
        }
    }

    @Nested
    class Deleting {

        @Test
        void nobodyHoldsIt_deletedAndEvicted() {
            when(roleRepository.findByTenantIdAndId(TENANT, CUSTOM_ID))
                    .thenReturn(Optional.of(custom("Helpdesk", Map.of())));

            service.deleteRole(CUSTOM_ID);

            verify(roleRepository).deleteByTenantIdAndId(TENANT, CUSTOM_ID);
            verify(invalidation).tenantChanged(TENANT);
        }

        @Test
        void heldByAPerson_refused() {
            when(userRepository.countHoldersByRole(TENANT, List.of(CUSTOM_ID), "ACTIVE"))
                    .thenReturn(List.of(new RoleHolderCount(CUSTOM_ID, 1)));

            assertHeldRoleRefused();
        }

        @Test
        void heldByAnOpenInvitation_refused() {
            when(invitationRepository.countHoldersByRole(TENANT, List.of(CUSTOM_ID), "PENDING"))
                    .thenReturn(List.of(new RoleHolderCount(CUSTOM_ID, 1)));

            assertHeldRoleRefused();
        }

        @Test
        void heldByAnApiKey_refused() {
            when(apiKeyRepository.countHoldersByRole(TENANT, List.of(CUSTOM_ID)))
                    .thenReturn(List.of(new RoleHolderCount(CUSTOM_ID, 1)));

            assertHeldRoleRefused();
        }

        private void assertHeldRoleRefused() {
            when(roleRepository.findByTenantIdAndId(TENANT, CUSTOM_ID))
                    .thenReturn(Optional.of(custom("Helpdesk", Map.of())));

            assertCode(() -> service.deleteRole(CUSTOM_ID), ErrorCode.ROLE_IN_USE);
            verify(roleRepository, never()).deleteByTenantIdAndId(anyString(), anyString());
            verify(invalidation, never()).tenantChanged(anyString());
        }

        @Test
        void builtIn_refused() {
            for (BuiltInRole builtIn : BuiltInRole.values()) {
                assertCode(() -> service.deleteRole(builtIn.getId()), ErrorCode.ROLE_LOCKED);
            }
        }

        @Test
        void unknown_notFound() {
            assertThat(catchThrowableOfType(RoleNotFoundException.class, () -> service.deleteRole(CUSTOM_ID)))
                    .isNotNull();
        }
    }

    @Test
    void customRoleOfAnotherTenant_notFound() {
        when(roleRepository.findByTenantIdAndId("tenant-2", CUSTOM_ID))
                .thenReturn(Optional.of(custom("Helpdesk", Map.of())));

        assertThat(catchThrowableOfType(RoleNotFoundException.class, () -> service.requireRole(CUSTOM_ID)))
                .isNotNull();
        assertThat(catchThrowableOfType(RoleNotFoundException.class, () -> service.deleteRole(CUSTOM_ID)))
                .isNotNull();
    }

    private static CreateRoleCommand command(String name, String template, AccessLevels levels) {
        return CreateRoleCommand.builder().name(name).template(template).levels(levels).build();
    }

    private static Role custom(String name, Map<String, String> levels) {
        return Role.builder().id(CUSTOM_ID).tenantId(TENANT).name(name).levels(new LinkedHashMap<>(levels))
                .version(3L).build();
    }

    private static Role override(BuiltInRole builtIn, Map<String, String> levels) {
        return Role.builder().id("65a0000000000000000000ff").tenantId(TENANT).name("Technician")
                .overrides(builtIn.getId()).levels(new LinkedHashMap<>(levels)).version(3L).build();
    }

    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        RoleConflictException refused = catchThrowableOfType(RoleConflictException.class, call);
        assertThat(refused).as("expected %s", code).isNotNull();
        assertThat(refused.getErrorCode()).isEqualTo(code);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        doAnswer(invocation -> {
            ((Consumer<T>) invocation.getArgument(0)).accept(bean);
            return null;
        }).when(provider).ifAvailable(any());
        when(provider.orderedStream()).thenAnswer(_ -> Stream.of(bean));
        return provider;
    }
}
