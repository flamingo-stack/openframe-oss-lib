package com.openframe.authz.service.user;

import com.openframe.authz.security.AuthAudit;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.retry.RetryOnOptimisticLockingFailure;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.auth.AuthUserRepository;
import com.openframe.authz.service.processor.UserEmailVerifiedProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.openframe.data.document.audit.AuditAction.AUTH_EMAIL_VERIFICATION_ACCEPT;
import static com.openframe.data.document.audit.AuditAction.USER_CREATE;
import static com.openframe.data.document.user.UserStatus.ACTIVE;
import static com.openframe.data.document.user.UserStatus.DELETED;
import static java.util.UUID.randomUUID;

/**
 * Simplified User Service for Authorization Server
 * Only essential operations needed for authentication and user management
 */
@Slf4j
@Service
@Transactional
@RequiredArgsConstructor
public class UserService {

    private final AuthUserRepository userRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final PasswordEncoder passwordEncoder;
    private final UserEmailVerifiedProcessor userEmailVerifiedProcessor;
    private final AuthAudit authAudit;

    public Optional<AuthUser> findById(String userId) {
        return userRepository.findById(userId);
    }

    public Optional<AuthUser> findActiveById(String userId) {
        return userRepository.findById(userId)
                .filter(user -> user.getStatus() == UserStatus.ACTIVE);
    }

    /**
     * Whether the email already has an ACTIVE account in a tenant OTHER than the given one.
     * Auto-provisioning consults this before creating a user: tenant registration enforces global
     * single-active-email, but the per-tenant provisioning guard alone would let a second tenant
     * mint a duplicate — after which every global findActiveByEmail throws
     * IncorrectResultSizeDataAccessException.
     */
    public boolean hasActiveAccountInAnotherTenant(String email, String tenantId) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        return userRepository.findAllByEmailAndStatus(normalized, ACTIVE).stream()
                .anyMatch(u -> !u.getTenantId().equals(tenantId));
    }

    /**
     * The single ACTIVE account for an email, across tenants. A duplicate (the global
     * single-active-email invariant broken by data) is logged with its accounts and thrown as a
     * plain IllegalStateException instead of Spring's non-unique-result exception. Users only see
     * the error code of the flow that called this.
     */
    public Optional<AuthUser> findActiveByEmail(String email) {
        List<AuthUser> active = userRepository.findAllByEmailAndStatus(email, ACTIVE);
        if (active.size() > 1) {
            log.warn("event=duplicate-active-email userIds={} tenantIds={}",
                    active.stream().map(AuthUser::getId).toList(),
                    active.stream().map(AuthUser::getTenantId).toList());
            throw new IllegalStateException(
                    "This email has active accounts in more than one organization. Please contact support.");
        }
        return active.stream().findFirst();
    }

    public boolean existsActiveByEmail(String email) {
        return !userRepository.findAllByEmailAndStatus(email, ACTIVE).isEmpty();
    }

    /** Tolerates the duplicates {@link #findActiveByEmail} throws on, so a caller can stay silent about them. */
    public List<AuthUser> findAllActiveByEmail(String email) {
        return userRepository.findAllByEmailAndStatus(email, ACTIVE);
    }

    public Optional<AuthUser> findActiveByEmailAndTenant(String email, String tenantId) {
        return userRepository.findByEmailAndTenantIdAndStatus(email, tenantId, ACTIVE);
    }

    public boolean existsByEmailAndTenant(String email, String tenantId) {
        return userRepository.existsByEmailAndTenantId(email, tenantId);
    }

    /**
     * Register a new user or reactivate an existing DELETED user within the same tenant.
     * Throws conflict if an ACTIVE user already exists in this tenant.
     */
    public AuthUser registerUser(String tenantId, String email, String firstName, String lastName, String password,
                                 List<UserRole> roles, String via) {
        return registerMember(tenantId, email, firstName, lastName, password, MemberAccess.legacy(roles), via);
    }

    /** {@link #registerUser(String, String, String, String, String, List, String)} with a role and customers. */
    public AuthUser registerMember(String tenantId, String email, String firstName, String lastName, String password,
                                   MemberAccess access, String via) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        var existing = userRepository.findByEmailAndTenantId(normalized, tenantId);
        return existing
                .map(u -> {
                    if (u.getStatus() == ACTIVE) {
                        throw new IllegalArgumentException("User with this email already exists in this tenant");
                    }
                    return reactivateMember(u, firstName, lastName, password, access, via);
                })
                .orElseGet(() -> createUser(tenantId, email, firstName, lastName, password, access));
    }

    /**
     * Register a user whose email is already proven — SSO signup where the IdP asserts the email,
     * or invitation acceptance (control of the mailbox is implied by receiving the invite).
     */
    public AuthUser registerVerifiedUser(String tenantId,
                                         String email,
                                         String firstName,
                                         String lastName,
                                         String password,
                                         List<UserRole> roles,
                                         String via) {
        return registerVerifiedMember(tenantId, email, firstName, lastName, password, MemberAccess.legacy(roles), via);
    }

    /** {@link #registerVerifiedUser(String, String, String, String, String, List, String)} with a role and customers. */
    public AuthUser registerVerifiedMember(String tenantId,
                                           String email,
                                           String firstName,
                                           String lastName,
                                           String password,
                                           MemberAccess access,
                                           String via) {
        AuthUser user = registerMember(tenantId, email, firstName, lastName, password, access, via);
        boolean verifiedBefore = user.isEmailVerified();
        user.setEmailVerified(true);
        AuthUser saved = userRepository.save(user);
        if (!verifiedBefore) {
            recordEmailVerified(saved, via);
        }
        return saved;
    }

    /**
     * Register a user via invitation.
     * Invitation acceptance implies control of the invited email address, so the created/reactivated user is verified.
     */
    public AuthUser registerUserFromInvitation(String tenantId,
                                              String email,
                                              String firstName,
                                              String lastName,
                                              String password,
                                              List<UserRole> roles) {
        return registerMemberFromInvitation(tenantId, email, firstName, lastName, password, MemberAccess.legacy(roles));
    }

    /** Register a user via invitation, with the invitation's role and customers. */
    public AuthUser registerMemberFromInvitation(String tenantId,
                                                 String email,
                                                 String firstName,
                                                 String lastName,
                                                 String password,
                                                 MemberAccess access) {
        return registerVerifiedMember(tenantId, email, firstName, lastName, password, access,
                AuditVia.INVITATION.getValue());
    }

    /**
     * Marks the user deleted and disables the API keys they created, which would otherwise keep
     * working for the departed account (and again if it is ever reactivated).
     */
    public void deactivateUser(AuthUser user) {
        user.setStatus(DELETED);
        userRepository.save(user);
        long disabledKeys = apiKeyRepository.disableAllByTenantIdAndUserId(user.getTenantId(), user.getId(), Instant.now());
        if (disabledKeys > 0) {
            log.info("Disabled {} API key(s) of deactivated user {}", disabledKeys, user.getId());
        }
    }

    public AuthUser reactivateUser(AuthUser user,
                                   String firstName,
                                   String lastName,
                                   String rawPassword,
                                   List<UserRole> roles,
                                   String via) {
        return reactivateMember(user, firstName, lastName, rawPassword, MemberAccess.legacy(roles), via);
    }

    /**
     * Restores a deleted user with what they are given now: an assignment from the account's previous life never
     * survives, so a restored person never keeps a role nobody gave them this time.
     */
    public AuthUser reactivateMember(AuthUser user,
                                     String firstName,
                                     String lastName,
                                     String rawPassword,
                                     MemberAccess access,
                                     String via) {
        return authAudit.restoreUser(user, via, () -> restoreAccount(user, firstName, lastName, rawPassword, access));
    }

    private AuthUser restoreAccount(AuthUser user,
                                    String firstName,
                                    String lastName,
                                    String rawPassword,
                                    MemberAccess access) {
        user.setFirstName(firstName);
        user.setLastName(lastName);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setRoles(access.roles());
        user.setAccess(access.access());
        user.setStatus(ACTIVE);
        revokeEarlierTokens(user);
        return userRepository.save(user);
    }

    private AuthUser createUser(String tenantId,
                                String email,
                                String firstName,
                                String lastName,
                                String rawPassword,
                                MemberAccess access) {
        AuthUser user = AuthUser.builder()
                .id(randomUUID().toString())
                // Set explicitly: with a pre-assigned id Spring Data treats the user as existing, so auditing never fills @CreatedDate.
                .createdAt(LocalDateTime.now())
                .tenantId(tenantId)
                .email(email)
                .firstName(firstName)
                .lastName(lastName)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .status(ACTIVE)
                .emailVerified(false)
                .roles(access.roles())
                .access(access.access())
                .loginProvider("LOCAL")
                .build();
        return userRepository.save(user);
    }

    /**
     * Sets a new password and revokes every access token issued before it: whoever changes a
     * password expects the old sessions to stop now, not when their tokens expire.
     */
    public void updatePassword(String userId, String rawPassword) {
        userRepository.findById(userId).ifPresentOrElse(user -> {
            user.setPasswordHash(passwordEncoder.encode(rawPassword));
            revokeEarlierTokens(user);
            userRepository.save(user);
        }, () -> {
            throw new IllegalArgumentException("User not found: " + userId);
        });
    }

    /**
     * Rejects every access token issued before now. A reactivated user must not get back the tokens
     * of the account's previous life, which the deleted status alone was keeping out.
     */
    private static void revokeEarlierTokens(AuthUser user) {
        user.setTokensRevokedAt(Instant.now().truncatedTo(ChronoUnit.SECONDS));
    }

    /**
     * Register or reactivate a user via SSO provider.
     * Sets emailVerified=true and loginProvider to the given provider.
     */
    @RetryOnOptimisticLockingFailure
    public AuthUser registerOrReactivateFromSso(String tenantId,
                                                String email,
                                                String firstName,
                                                String lastName,
                                                List<UserRole> roles,
                                                String providerRegistrationId) {
        return registerOrReactivateMemberFromSso(tenantId, email, firstName, lastName, MemberAccess.legacy(roles),
                providerRegistrationId);
    }

    /**
     * {@link #registerOrReactivateFromSso(String, String, String, String, List, String)} with a role and
     * customers for a person it creates or restores; an active person keeps theirs.
     */
    @RetryOnOptimisticLockingFailure
    public AuthUser registerOrReactivateMemberFromSso(String tenantId,
                                                      String email,
                                                      String firstName,
                                                      String lastName,
                                                      MemberAccess access,
                                                      String providerRegistrationId) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        var existing = userRepository.findByEmailAndTenantId(normalized, tenantId);
        return existing
                .map(u -> {
                    if (u.getStatus() == ACTIVE) {
                        boolean verifiedBefore = u.isEmailVerified();
                        u.setEmailVerified(true);
                        u.setLoginProvider(providerRegistrationId);
                        backfillNameIfBlank(u, firstName, lastName);
                        AuthUser saved = userRepository.save(u);
                        if (!verifiedBefore) {
                            recordEmailVerified(saved, providerRegistrationId);
                        }
                        return saved;
                    }
                    return reactivateUserFromSso(u, firstName, lastName, access, providerRegistrationId);
                })
                .orElseGet(() -> createUserFromSso(tenantId, email, firstName, lastName, access, providerRegistrationId));
    }

    /**
     * Backfill first/last name for an existing user when the value is currently blank and SSO
     * now provides one. Existing non-blank names are never overwritten, so manual edits are preserved.
     */
    private void backfillNameIfBlank(AuthUser user, String firstName, String lastName) {
        if (isBlank(user.getFirstName()) && firstName != null && !firstName.isBlank()) {
            user.setFirstName(firstName);
        }
        if (isBlank(user.getLastName()) && lastName != null && !lastName.isBlank()) {
            user.setLastName(lastName);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private AuthUser reactivateUserFromSso(AuthUser user,
                                           String firstName,
                                           String lastName,
                                           MemberAccess access,
                                           String providerRegistrationId) {
        String randomPassword = randomUUID().toString();
        boolean verifiedBefore = user.isEmailVerified();
        AuthUser restored = authAudit.restoreUser(user, providerRegistrationId,
                () -> restoreSsoAccount(user, firstName, lastName, randomPassword, access, providerRegistrationId));
        if (!verifiedBefore) {
            recordEmailVerified(restored, providerRegistrationId);
        }
        return restored;
    }

    private AuthUser restoreSsoAccount(AuthUser user,
                                       String firstName,
                                       String lastName,
                                       String rawPassword,
                                       MemberAccess access,
                                       String providerRegistrationId) {
        user.setEmailVerified(true);
        user.setLoginProvider(providerRegistrationId);
        return restoreAccount(user, firstName, lastName, rawPassword, access);
    }

    private void recordEmailVerified(AuthUser user, String via) {
        authAudit.recordVia(AUTH_EMAIL_VERIFICATION_ACCEPT, user, via);
    }

    private AuthUser createUserFromSso(String tenantId,
                                       String email,
                                       String firstName,
                                       String lastName,
                                       MemberAccess access,
                                       String providerRegistrationId) {
        String randomPassword = randomUUID().toString();
        AuthUser user = AuthUser.builder()
                .id(randomUUID().toString())
                // Set explicitly: with a pre-assigned id Spring Data treats the user as existing, so auditing never fills @CreatedDate.
                .createdAt(LocalDateTime.now())
                .tenantId(tenantId)
                .email(email)
                .firstName(firstName)
                .lastName(lastName)
                .passwordHash(passwordEncoder.encode(randomPassword))
                .status(ACTIVE)
                .emailVerified(true)
                .roles(access.roles())
                .access(access.access())
                .loginProvider(providerRegistrationId)
                .build();
        AuthUser created = userRepository.save(user);
        authAudit.recordVia(USER_CREATE, created, providerRegistrationId);
        recordEmailVerified(created, providerRegistrationId);
        return created;
    }

    /**
     * Update lastLogin timestamp for a user identified by email within the given tenant.
     * No-op if user is not found.
     */
    public void touchLastLogin(String email, String tenantId) {
        if (email == null || tenantId == null) {
            return;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        userRepository.updateLastLogin(normalized, tenantId, now);
    }

    /**
     * Stamp lastLogin for a user an SSO flow has just signed in with its real tenant, after
     * AuthSuccessHandler ran under the onboarding pseudo-tenant or before the account existed.
     * Best effort like AuthSuccessHandler: a failed write must not fail a sign-in already allowed.
     */
    public void recordSsoLogin(AuthUser user) {
        String email = user.getEmail();
        String tenantId = user.getTenantId();
        try {
            touchLastLogin(email, tenantId);
        } catch (RuntimeException e) {
            String userId = user.getId();
            log.warn("Failed to update lastLogin after SSO sign-in for user {}", userId, e);
        }
    }

    /**
     * Mark user's email as verified.
     */
    @RetryOnOptimisticLockingFailure
    public void markEmailVerified(String userId, String via) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        userRepository.findById(userId).ifPresent(user -> {
            if (user.isEmailVerified()) {
                return;
            }
            user.setEmailVerified(true);
            AuthUser saved = userRepository.save(user);
            recordEmailVerified(saved, via);
            if (saved.isEmailVerified()) {
                userEmailVerifiedProcessor.postProcessEmailVerified(saved);
            }
        });
    }
}