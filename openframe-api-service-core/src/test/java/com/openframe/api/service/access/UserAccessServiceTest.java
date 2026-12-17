package com.openframe.api.service.access;

import com.openframe.api.exception.UserNotFoundException;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.access.AccessCacheInvalidation;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.exception.OperationNotAllowedException;
import com.openframe.api.exception.RoleConflictException;
import com.openframe.api.service.processor.UserProcessor;
import com.openframe.core.exception.ErrorCode;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.CustomerScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Changing a person's role and customers: the invariants, and the effects of every change. */
class UserAccessServiceTest {

    private static final String TENANT = "tenant-1";

    private final UserRepository userRepository = mock(UserRepository.class);
    private final RoleService roleService = mock(RoleService.class);
    private final RolesFeature rolesFeature = mock(RolesFeature.class);
    private final CustomerScopeService customerScopeService = mock(CustomerScopeService.class);
    private final AccessCacheInvalidation invalidation = mock(AccessCacheInvalidation.class);
    private final ApiKeyAccessReconciler reconciler = mock(ApiKeyAccessReconciler.class);
    private final UserProcessor userProcessor = mock(UserProcessor.class);
    private final TenantIdProvider tenantIdProvider = mock(TenantIdProvider.class);

    private UserAccessService service;

    @BeforeEach
    void setUp() {
        when(rolesFeature.isEnabled()).thenReturn(true);
        when(roleService.requireRole(any())).thenAnswer(invocation ->
                RoleView.builder().id(invocation.getArgument(0)).build());
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        AccessChangeEffects effects = new AccessChangeEffects(provider(invalidation), reconciler);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        service = new UserAccessService(userRepository, roleService, rolesFeature, customerScopeService, effects,
                userProcessor, tenantIdProvider);
    }

    @Test
    void legacyAdminToTechnician_storesTheRole_dropsAdmin_revokesTokens_evicts_andChecksKeys() {
        User user = user("u2", UserStatus.ACTIVE, UserRole.ADMIN);
        Instant before = Instant.now().minusSeconds(1);

        User saved = service.setAccess("u2", "TECHNICIAN", CustomerScope.allCustomers());

        assertThat(saved.getAccess().getRoleId()).isEqualTo("TECHNICIAN");
        assertThat(saved.getAccess().getScope().getType()).isEqualTo(ScopeType.ALL);
        assertThat(saved.getRoles()).isEmpty();
        assertThat(saved.getTokensRevokedAt()).isAfter(before);
        verify(userRepository).save(user);
        verify(userProcessor).postProcessUserUpdated(user);
        verify(invalidation).userChanged(TENANT, "u2");
        verify(reconciler).disableKeysWiderThanOwner(TENANT, "u2");
    }

    @Test
    void toAdmin_legacyRolesSayAdmin_andEveryCustomerWhateverWasSent() {
        user("u2", UserStatus.ACTIVE);
        when(rolesFeature.isCustomerScopeEnabled()).thenReturn(true);

        User saved = service.setAccess("u2", "ADMIN", CustomerScope.of(Set.of("org-1")));

        assertThat(saved.getRoles()).containsExactly(UserRole.ADMIN);
        assertThat(saved.getAccess().getScope().getType()).isEqualTo(ScopeType.ALL);
        verifyNoInteractions(customerScopeService);
    }

    @Test
    void sameAccessAgain_changesNothing() {
        User user = user("u2", UserStatus.ACTIVE);
        user.setAccess(AccessAssignment.builder().roleId("TECHNICIAN").scope(ScopeAssignment.allCustomers()).build());

        service.setAccess("u2", "TECHNICIAN", CustomerScope.allCustomers());

        assertThat(user.getTokensRevokedAt()).isNull();
        verify(userRepository, never()).save(any());
        verifyNoInteractions(invalidation, reconciler);
    }

    @Test
    void theOwner_neverChanged() {
        user("u2", UserStatus.ACTIVE, UserRole.OWNER);

        Throwable refused = catchThrowable(() -> service.setAccess("u2", "ADMIN", CustomerScope.allCustomers()));

        assertThat(refused).isInstanceOf(OperationNotAllowedException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void theOwnerRole_neverGiven() {
        user("u2", UserStatus.ACTIVE, UserRole.ADMIN);

        assertThat(catchThrowable(() -> service.setAccess("u2", "OWNER", CustomerScope.allCustomers())))
                .isInstanceOf(OperationNotAllowedException.class);
    }

    @Test
    void someoneDeleted_refused() {
        user("u2", UserStatus.DELETED, UserRole.ADMIN);

        assertThat(catchThrowable(() -> service.setAccess("u2", "TECHNICIAN", CustomerScope.allCustomers())))
                .isInstanceOf(OperationNotAllowedException.class);
    }

    @Test
    void roleBelowAdminWhileRolesOff_refused() {
        user("u2", UserStatus.ACTIVE, UserRole.ADMIN);
        when(rolesFeature.isEnabled()).thenReturn(false);

        RoleConflictException refused = catchThrowableOfType(RoleConflictException.class,
                () -> service.setAccess("u2", "TECHNICIAN", CustomerScope.allCustomers()));

        assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.ROLES_NOT_ENABLED);
    }

    @Test
    void namedCustomersWhileScopeOff_refused() {
        user("u2", UserStatus.ACTIVE, UserRole.ADMIN);

        RoleConflictException refused = catchThrowableOfType(RoleConflictException.class,
                () -> service.setAccess("u2", "TECHNICIAN", CustomerScope.of(Set.of("org-1"))));

        assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.CUSTOMER_SCOPE_NOT_ENABLED);
    }

    @Test
    void namedCustomersWhileScopeOn_checkedAgainstTheTenantsCustomers() {
        user("u2", UserStatus.ACTIVE, UserRole.ADMIN);
        when(rolesFeature.isCustomerScopeEnabled()).thenReturn(true);
        when(customerScopeService.requireCustomers(Set.of("org-1"))).thenReturn(CustomerScope.of(Set.of("org-1")));

        User saved = service.setAccess("u2", "TECHNICIAN", CustomerScope.of(Set.of("org-1")));

        assertThat(saved.getAccess().getScope().getType()).isEqualTo(ScopeType.ORGANIZATIONS);
        assertThat(saved.getAccess().getScope().getOrganizationIds()).containsExactly("org-1");
    }

    @Test
    void personOfAnotherTenant_notFound_nothingWritten() {
        User elsewhere = User.builder().id("u9").tenantId("tenant-2").status(UserStatus.ACTIVE)
                .roles(new ArrayList<>(List.of(UserRole.ADMIN))).build();
        when(userRepository.findById("u9")).thenReturn(Optional.of(elsewhere));
        when(userRepository.findByTenantIdAndId("tenant-2", "u9")).thenReturn(Optional.of(elsewhere));

        assertThat(catchThrowable(() -> service.setAccess("u9", "TECHNICIAN", CustomerScope.allCustomers())))
                .isInstanceOf(UserNotFoundException.class);
        verify(userRepository, never()).save(any());
        verifyNoInteractions(invalidation, reconciler);
    }

    @Test
    void assignmentOf_legacyRolesAndStoredAccess() {
        User owner = User.builder().id("o").roles(List.of(UserRole.OWNER)).build();
        User nobody = User.builder().id("n").roles(List.of()).build();

        assertThat(UserAccessService.assignmentOf(owner).roleId()).isEqualTo("OWNER");
        assertThat(UserAccessService.assignmentOf(nobody).roleId()).isEqualTo(MemberAssignment.NO_ROLE);
        assertThat(UserAccessService.assignmentOf(nobody).scope().organizationIds()).isEmpty();
    }

    private User user(String id, UserStatus status, UserRole... roles) {
        User user = User.builder().id(id).tenantId(TENANT).email(id + "@acme.io").status(status)
                .roles(new ArrayList<>(List.of(roles))).build();
        when(userRepository.findByTenantIdAndId(TENANT, id)).thenReturn(Optional.of(user));
        return user;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        doAnswer(invocation -> {
            ((Consumer<T>) invocation.getArgument(0)).accept(bean);
            return null;
        }).when(provider).ifAvailable(any());
        return provider;
    }
}
