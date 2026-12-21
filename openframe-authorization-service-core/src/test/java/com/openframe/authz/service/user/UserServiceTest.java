package com.openframe.authz.service.user;

import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.service.processor.UserEmailVerifiedProcessor;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.auth.AuthUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static com.openframe.authz.support.SsoTestFixtures.activeUser;
import static com.openframe.data.document.audit.AuditAction.AUTH_EMAIL_VERIFICATION_ACCEPT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private AuthUserRepository repository;
    @Mock
    private ApiKeyRepository apiKeyRepository;
    @Mock
    private UserEmailVerifiedProcessor verifiedProcessor;
    @Mock
    private AuthAudit authAudit;

    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(repository, apiKeyRepository, encoder, verifiedProcessor, authAudit);
        lenient().when(repository.save(any(AuthUser.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void deactivateUser_marksItDeletedAndDisablesItsApiKeys() {
        AuthUser user = activeUser("u-1", "tenant-a", "ada@acme.com");

        service.deactivateUser(user);

        assertThat(user.getStatus()).isEqualTo(UserStatus.DELETED);
        verify(repository).save(user);
        verify(apiKeyRepository).disableAllByTenantIdAndUserId(eq("tenant-a"), eq("u-1"), any(Instant.class));
    }

    @Test
    void registerMemberFromInvitation_storesTheAssignmentAndTheRolesItStandsFor() {
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.empty());
        AccessAssignment technician = AccessAssignment.builder().roleId("TECHNICIAN")
                .scope(ScopeAssignment.allCustomers()).build();

        AuthUser created = service.registerMemberFromInvitation("t", "ada@acme.com", "Ada", "L", "Str0ng-password!",
                MemberAccess.of(technician));

        assertThat(created.getAccess()).isEqualTo(technician);
        assertThat(created.getRoles()).isEmpty();
    }

    @Test
    void registerUserFromInvitation_legacyRoles_noAssignmentAsToday() {
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.empty());

        AuthUser created = service.registerUserFromInvitation("t", "ada@acme.com", "Ada", "L", "Str0ng-password!",
                List.of(UserRole.ADMIN));

        assertThat(created.getAccess()).isNull();
        assertThat(created.getRoles()).containsExactly(UserRole.ADMIN);
    }

    @Test
    void reactivation_dropsAnAssignmentFromTheAccountsPreviousLife() {
        AuthUser previous = deleted("ada@acme.com");
        previous.setAccess(AccessAssignment.builder().roleId("ADMIN").scope(ScopeAssignment.allCustomers()).build());
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.of(previous));
        // the audit runs the restore it records
        when(authAudit.restoreUser(any(AuthUser.class), anyString(), any()))
                .thenAnswer(invocation -> invocation.<Supplier<AuthUser>>getArgument(2).get());

        AccessAssignment readOnly = AccessAssignment.builder().roleId("READ_ONLY")
                .scope(ScopeAssignment.allCustomers()).build();

        AuthUser restored = service.registerOrReactivateMemberFromSso("t", "ada@acme.com", "Ada", "L",
                MemberAccess.of(readOnly), "google");

        assertThat(restored.getAccess()).isEqualTo(readOnly);
        assertThat(restored.getRoles()).isEmpty();
        assertThat(restored.getStatus()).isEqualTo(UserStatus.ACTIVE);
    }

    private static AuthUser deleted(String email) {
        AuthUser user = activeUser("old", "t", email);
        user.setStatus(UserStatus.DELETED);
        return user;
    }

    private static AuthUser account(UserStatus status, boolean emailVerified) {
        AuthUser user = activeUser("old", "t", "ada@acme.com");
        user.setStatus(status);
        user.setEmailVerified(emailVerified);
        return user;
    }

    private void restoresAs(AuthUser deletedAccount, AuthUser restored) {
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.of(deletedAccount));
        doReturn(restored).when(authAudit).restoreUser(eq(deletedAccount), anyString(), any());
    }

    @Test
    void shouldFindTheSingleActiveAccountByEmail() {
        AuthUser only = activeUser("u", "t", "ada@acme.com");
        when(repository.findAllByEmailAndStatus("ada@acme.com", UserStatus.ACTIVE)).thenReturn(List.of(only));

        assertThat(service.findActiveByEmail("ada@acme.com")).contains(only);
    }

    @Test
    void shouldFindNothingForEmailWithoutActiveAccount() {
        when(repository.findAllByEmailAndStatus("ada@acme.com", UserStatus.ACTIVE)).thenReturn(List.of());

        assertThat(service.findActiveByEmail("ada@acme.com")).isEmpty();
        assertThat(service.existsActiveByEmail("ada@acme.com")).isFalse();
    }

    @Test
    void shouldRefuseEmailActiveInTwoTenantsButStillReportItExists() {
        when(repository.findAllByEmailAndStatus("ada@acme.com", UserStatus.ACTIVE))
                .thenReturn(List.of(activeUser("u1", "t1", "ada@acme.com"), activeUser("u2", "t2", "ada@acme.com")));

        assertThatThrownBy(() -> service.findActiveByEmail("ada@acme.com"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("more than one organization");
        assertThat(service.existsActiveByEmail("ada@acme.com")).isTrue();
    }

    @Test
    void shouldCreateUserWithEncodedPasswordAndLocalProvider() {
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.empty());

        AuthUser user = service.registerUser("t", "ada@acme.com", "Ada", "L", "Str0ng-password!", List.of(UserRole.ADMIN),
                AuditVia.SIGNUP.getValue());

        assertThat(user.getPasswordHash()).isNotEqualTo("Str0ng-password!");
        assertThat(encoder.matches("Str0ng-password!", user.getPasswordHash())).isTrue();
        assertThat(user.getLoginProvider()).isEqualTo("LOCAL");
        assertThat(user.isEmailVerified()).isFalse();
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getCreatedAt()).isNotNull();
    }

    @Test
    void shouldRejectRegistrationOfActiveEmailInSameTenant() {
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.of(activeUser("u", "t", "ada@acme.com")));

        assertThatThrownBy(() -> service.registerUser("t", " Ada@Acme.com ", "A", "L", "p", List.of(), AuditVia.SIGNUP.getValue()))
                .hasMessageContaining("already exists in this tenant");
    }

    @Test
    void shouldReactivateDeletedUserWithNewPasswordAndRoles() {
        AuthUser old = deleted("ada@acme.com");
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.of(old));

        AuthUser user = service.registerUser("t", "ada@acme.com", "New", "Name", "N3w-password!", List.of(UserRole.OWNER),
                AuditVia.SIGNUP.getValue());

        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getRoles()).containsExactly(UserRole.OWNER);
        assertThat(encoder.matches("N3w-password!", user.getPasswordHash())).isTrue();
    }

    @Test
    void registerVerifiedUser_restoredAccountAlreadyVerified_recordsNoVerification() {
        AuthUser restored = account(UserStatus.ACTIVE, true);
        restoresAs(account(UserStatus.DELETED, true), restored);

        service.registerVerifiedUser("t", "ada@acme.com", "Ada", "L", "Str0ng-password!", List.of(UserRole.OWNER),
                "signup");

        verify(authAudit, never()).recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, restored, "signup");
    }

    @Test
    void registerVerifiedUser_restoredAccountNotVerified_recordsVerificationVia() {
        AuthUser restored = account(UserStatus.ACTIVE, false);
        restoresAs(account(UserStatus.DELETED, false), restored);

        service.registerVerifiedUser("t", "ada@acme.com", "Ada", "L", "Str0ng-password!", List.of(UserRole.OWNER),
                "signup");

        verify(authAudit).recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, restored, "signup");
    }

    @Test
    void shouldCreateSsoUserVerifiedWithUnguessablePassword() {
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.empty());

        AuthUser user = service.registerOrReactivateFromSso("t", "ada@acme.com", "Ada", "L", List.of(UserRole.ADMIN), "google");

        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.getLoginProvider()).isEqualTo("google");
        assertThat(user.getPasswordHash()).isNotBlank();
        assertThat(encoder.matches("", user.getPasswordHash())).isFalse();
    }

    @Test
    void shouldRefreshActiveUserOnSsoWithoutOverwritingNames() {
        AuthUser existing = activeUser("u", "t", "ada@acme.com");
        existing.setFirstName("Kept");
        existing.setLastName("");
        existing.setPasswordHash("hash");
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.of(existing));

        AuthUser user = service.registerOrReactivateFromSso("t", "ada@acme.com", "Other", "Filled", List.of(UserRole.ADMIN), "microsoft");

        assertThat(user.getFirstName()).isEqualTo("Kept");
        assertThat(user.getLastName()).isEqualTo("Filled");
        assertThat(user.getPasswordHash()).isEqualTo("hash");
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.getLoginProvider()).isEqualTo("microsoft");
    }

    @Test
    void registerOrReactivateFromSso_activeUserAlreadyVerified_recordsNoVerification() {
        AuthUser verified = account(UserStatus.ACTIVE, true);
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.of(verified));

        service.registerOrReactivateFromSso("t", "ada@acme.com", "Ada", "L", List.of(UserRole.ADMIN), "google");

        verify(authAudit, never()).recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, verified, "google");
    }

    @Test
    void registerOrReactivateFromSso_activeUserNotVerified_recordsVerificationViaProvider() {
        AuthUser unverified = account(UserStatus.ACTIVE, false);
        when(repository.findByEmailAndTenantId("ada@acme.com", "t")).thenReturn(Optional.of(unverified));

        service.registerOrReactivateFromSso("t", "ada@acme.com", "Ada", "L", List.of(UserRole.ADMIN), "google");

        verify(authAudit).recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, unverified, "google");
    }

    @Test
    void registerOrReactivateFromSso_deletedUserAlreadyVerified_recordsNoVerification() {
        AuthUser restored = account(UserStatus.ACTIVE, true);
        restoresAs(account(UserStatus.DELETED, true), restored);

        service.registerOrReactivateFromSso("t", "ada@acme.com", "Ada", "L", List.of(UserRole.ADMIN), "google");

        verify(authAudit, never()).recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, restored, "google");
    }

    @Test
    void registerOrReactivateFromSso_deletedUserNotVerified_recordsVerificationAfterTheRestore() {
        AuthUser restored = account(UserStatus.ACTIVE, true);
        restoresAs(account(UserStatus.DELETED, false), restored);

        service.registerOrReactivateFromSso("t", "ada@acme.com", "Ada", "L", List.of(UserRole.ADMIN), "google");

        verify(authAudit).recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, restored, "google");
    }

    @Test
    void shouldDetectActiveAccountOnlyInOtherTenants() {
        when(repository.findAllByEmailAndStatus("ada@acme.com", UserStatus.ACTIVE))
                .thenReturn(List.of(activeUser("u", "t", "ada@acme.com")));

        assertThat(service.hasActiveAccountInAnotherTenant(" ADA@acme.com", "t")).isFalse();
        assertThat(service.hasActiveAccountInAnotherTenant("ada@acme.com", "other")).isTrue();
    }

    @Test
    void shouldFireVerifiedProcessorOnlyOnFirstVerification() {
        AuthUser unverified = activeUser("u", "t", "a@acme.com");
        AuthUser verified = activeUser("v", "t", "b@acme.com");
        verified.setEmailVerified(true);
        when(repository.findById("u")).thenReturn(Optional.of(unverified));
        when(repository.findById("v")).thenReturn(Optional.of(verified));

        service.markEmailVerified("u", AuditVia.LINK.getValue());
        service.markEmailVerified("v", AuditVia.LINK.getValue());
        service.markEmailVerified(" ", AuditVia.LINK.getValue());

        verify(verifiedProcessor).postProcessEmailVerified(unverified);
        verify(verifiedProcessor, never()).postProcessEmailVerified(verified);
    }

    @Test
    void markEmailVerified_alreadyVerified_recordsNoVerification() {
        AuthUser verified = account(UserStatus.ACTIVE, true);
        when(repository.findById("old")).thenReturn(Optional.of(verified));

        service.markEmailVerified("old", "google");

        verify(authAudit, never()).recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, verified, "google");
    }

    @Test
    void markEmailVerified_notVerified_recordsVerificationVia() {
        AuthUser unverified = account(UserStatus.ACTIVE, false);
        when(repository.findById("old")).thenReturn(Optional.of(unverified));

        service.markEmailVerified("old", "google");

        verify(authAudit).recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, unverified, "google");
    }

    @Test
    void shouldExcludeInactiveUsersFromActiveLookupById() {
        when(repository.findById("old")).thenReturn(Optional.of(deleted("a@acme.com")));

        assertThat(service.findActiveById("old")).isEmpty();
    }

    @Test
    void reactivateUser_deletedUser_revokesTokensOfPreviousLife() {
        // setup
        AuthUser user = deleted("a@acme.com");
        Instant before = Instant.now().minusSeconds(1);
        when(authAudit.restoreUser(eq(user), eq(AuditVia.SIGNUP.getValue()), any()))
                .thenAnswer(call -> call.<Supplier<AuthUser>>getArgument(2).get());

        // execution
        AuthUser reactivated = service.reactivateUser(user, "Ada", "Lovelace", "secret", List.of(UserRole.ADMIN),
                AuditVia.SIGNUP.getValue());

        // verifications
        assertThat(reactivated.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(reactivated.getTokensRevokedAt()).isAfter(before);
    }

    @Test
    void shouldFailPasswordUpdateForUnknownUser() {
        when(repository.findById("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updatePassword("ghost", "p")).hasMessageContaining("User not found");
    }

    @Test
    void shouldStampLastLoginWithATargetedUpdateInsteadOfASave() {
        service.touchLastLogin(" Ada@Acme.com ", "t");

        verify(repository).updateLastLogin(eq("ada@acme.com"), eq("t"), any(Instant.class));
        verify(repository, never()).save(any(AuthUser.class));
    }

    @Test
    void shouldRecordSsoLoginWithTheUsersOwnTenant() {
        service.recordSsoLogin(activeUser("u", "tenant-9", "Ada@Acme.com"));

        verify(repository).updateLastLogin(eq("ada@acme.com"), eq("tenant-9"), any(Instant.class));
    }

    @Test
    void shouldNotFailTheSignInWhenRecordingSsoLoginFails() {
        doThrow(new IllegalStateException("db down")).when(repository)
                .updateLastLogin(eq("ada@acme.com"), eq("tenant-9"), any(Instant.class));

        assertThatCode(() -> service.recordSsoLogin(activeUser("u", "tenant-9", "ada@acme.com")))
                .doesNotThrowAnyException();
    }
}
