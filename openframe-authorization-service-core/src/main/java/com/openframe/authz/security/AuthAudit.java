package com.openframe.authz.security;

import com.github.f4b6a3.ulid.UlidCreator;
import com.openframe.audit.ActionOutcome;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditOutcomeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditScope;
import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.dto.TenantRegistrationRequest;
import com.openframe.authz.service.auth.strategy.SsoProviderRegistry;
import com.openframe.authz.util.SsoAuthentication;
import com.openframe.authz.web.ClientIp;
import com.openframe.core.exception.AuthErrorCode;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.core.validation.ValidEmail;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.auth.AppleUserToken;
import com.openframe.data.document.auth.AuthInvitation;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.repository.auth.AuthUserRepository;
import com.openframe.data.repository.tenant.TenantRepository;
import com.openframe.data.service.AuditTenantResolver;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.experimental.Accessors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static com.openframe.audit.AuditOutcomeResolver.UNEXPECTED_FAILURE_REASON;
import static com.openframe.authz.security.SsoRegistrationConstants.ONBOARDING_TENANT_ID;
import static com.openframe.core.exception.AuthErrorCode.ACCOUNT_NOT_FOUND;
import static com.openframe.core.exception.AuthErrorCode.PASSWORD_LOGIN_DISABLED;
import static com.openframe.data.document.audit.AuditAction.AUTH_EMAIL_VERIFICATION_REQUEST;
import static com.openframe.data.document.audit.AuditAction.AUTH_LOGIN;
import static com.openframe.data.document.audit.AuditAction.AUTH_LOGIN_FAIL;
import static com.openframe.data.document.audit.AuditAction.AUTH_LOGOUT;
import static com.openframe.data.document.audit.AuditAction.AUTH_PASSWORD_CHANGE;
import static com.openframe.data.document.audit.AuditAction.AUTH_PASSWORD_RESET_REQUEST;
import static com.openframe.data.document.audit.AuditAction.INVITATION_ACCEPT;
import static com.openframe.data.document.audit.AuditAction.SSO_IDENTITY_LINK;
import static com.openframe.data.document.audit.AuditAction.TENANT_REGISTER;
import static com.openframe.data.document.audit.AuditAction.USER_APPLE_TOKEN_REVOKE;
import static com.openframe.data.document.audit.AuditAction.USER_CREATE;
import static com.openframe.data.document.audit.AuditAction.USER_RESTORE;
import static com.openframe.data.document.audit.AuditAction.USER_TENANT_MOVE;
import static com.openframe.data.document.audit.AuditDetailKey.AGREE_TERMS;
import static com.openframe.data.document.audit.AuditDetailKey.DOMAIN;
import static com.openframe.data.document.audit.AuditDetailKey.PROVIDER;
import static com.openframe.data.document.audit.AuditDetailKey.PROVIDER_EMAIL;
import static com.openframe.data.document.audit.AuditDetailKey.REVOKED_SESSIONS;
import static com.openframe.data.document.audit.AuditDetailKey.REVOKED_WITH_APPLE;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS;
import static com.openframe.data.document.audit.AuditDetailKey.VIA;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.user.UserStatus.ACTIVE;
import static com.openframe.data.model.audit.AuditConstants.ONCE_WINDOW;
import static com.openframe.data.model.audit.AuditConstants.SESSION_ATTRIBUTE;

@Slf4j
@Component
@RequiredArgsConstructor
public class AuthAudit {

    // How the person signed in or how the change came about
    public static final String PASSWORD = "password";
    public static final String EMAIL_LINK = "email-link";
    public static final String SIGNUP_TICKET = "signup-ticket";
    public static final String SIGNUP = "signup";
    public static final String INVITATION = "invitation";
    public static final String LINK = "link";
    public static final String TEST_ACCOUNT = "test-account";
    private static final String SSO = "sso";

    // Refusal reasons
    private static final String IDENTITY_LINKED_TO_ANOTHER_USER = "IDENTITY_LINKED_TO_ANOTHER_USER";
    private static final String PASSWORD_NOT_SET = "PASSWORD_NOT_SET";
    private static final String WRONG_PASSWORD = "WRONG_PASSWORD";
    public static final String TOO_MANY_ATTEMPTS = "TOO_MANY_ATTEMPTS";
    public static final String RESET_LINK_INVALID = "RESET_LINK_INVALID";
    public static final String INVITATION_NOT_FOUND = "INVITATION_NOT_FOUND";
    public static final String CANNOT_JOIN = "CANNOT_JOIN";

    private static final ActionOutcome UNEXPECTED_FAILURE = new ActionOutcome(FAILURE, UNEXPECTED_FAILURE_REASON);
    private static final String USER_ID_CLAIM = "userId";
    private static final int MAX_EMAIL_LENGTH = 254;
    private static final Pattern EMAIL = Pattern.compile(ValidEmail.DEFAULT_REGEX);
    private static final ThreadLocal<ParentSignIn> PARENT_SIGN_IN = new ThreadLocal<>();

    private final AuditRecorder auditRecorder;
    private final AuditOutcomeResolver outcomeResolver;
    private final AuditTenantResolver tenantResolver;
    private final AuthUserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final SsoProviderRegistry ssoProviderRegistry;
    private final OAuth2AuthorizationService authorizationService;
    private final AuditedMethodRunner auditedMethodRunner;

    public ParentSignIn startSignIn(String provider) {
        return startSignIn(provider, null);
    }

    public ParentSignIn startSignIn(String provider, String sessionId) {
        if (!auditedMethodRunner.isEnabled()) {
            return new ParentSignIn(null, provider, sessionId, null);
        }
        String eventId = UlidCreator.getUlid().toString();
        ParentSignIn signIn = new ParentSignIn(eventId, provider, sessionId, declareParent(eventId, sessionId));
        PARENT_SIGN_IN.set(signIn);
        return signIn;
    }

    public SignIn signIn(String provider) {
        return Objects.requireNonNullElseGet(PARENT_SIGN_IN.get(), () -> new SignIn(null, provider, null));
    }

    public SignIn ssoSignIn(String typedProvider) {
        String provider = typedProvider.strip();
        return signIn(ssoProviderRegistry.isSupported(provider) ? provider.toLowerCase(Locale.ROOT) : SSO);
    }

    public void passwordSignInFailed(String typedEmail, AuthenticationException failure) {
        tryToRecord(AUTH_LOGIN_FAIL, () -> {
            String typed = trimmedWithinEmailLength(typedEmail);
            AuthUser account = activeAccount(typed);
            String email = normalized(account == null ? emailShaped(typed) : typed);
            boolean countedByLimiter = failure instanceof BadCredentialsException && !(failure instanceof LoginThrottledException);
            boolean uncountedStranger = account == null && !countedByLimiter;
            String repeatedBy = email == null || uncountedStranger ? ClientIp.current() : email;
            ActionOutcome outcome = passwordFailureOutcome(failure, account);
            new SignIn(null, PASSWORD, null).setEmail(email).recordFailure(account, outcome, repeatedBy);
        });
    }

    public record EndingSession(AuthUser user, String sessionId) {
    }

    public Optional<EndingSession> sessionEndedBy(String refreshToken) {
        if (!auditedMethodRunner.isEnabled()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(authorizationService.findByToken(refreshToken, OAuth2TokenType.REFRESH_TOKEN))
                    .filter(session -> session.getRefreshToken().isActive())
                    .flatMap(this::endingSessionOf);
        } catch (RuntimeException e) {
            log.error("Audit event {} not recorded", AUTH_LOGOUT.getName(), e);
            return Optional.empty();
        }
    }

    private Optional<EndingSession> endingSessionOf(OAuth2Authorization session) {
        return Optional.ofNullable(session.getAccessToken())
                .map(OAuth2Authorization.Token::getClaims)
                .map(claims -> (String) claims.get(USER_ID_CLAIM))
                .flatMap(userRepository::findById)
                .filter(user -> user.getStatus() == ACTIVE)
                .map(user -> new EndingSession(user, sessionOf(session)));
    }

    public void recordLogout(EndingSession ended) {
        tryToRecord(AUTH_LOGOUT, () -> {
            AuditRequestInfo requestInfo = auditRecorder.requestInfo().withSessionId(ended.sessionId());
            auditRecorder.record(eventOf(AUTH_LOGOUT, ended.user()).build(),
                    new AuditContext(actorOf(ended.user()), requestInfo, null));
        });
    }

    public static String sessionOf(OAuth2Authorization authorization) {
        return Objects.requireNonNullElse(authorization.getAttribute(SESSION_ATTRIBUTE), authorization.getId());
    }

    public void recordVia(AuditAction action, AuthUser user, String via) {
        record(action, user, Map.of(VIA.getKey(), via));
    }

    private void record(AuditAction action, AuthUser user, Map<String, Object> details) {
        tryToRecord(action, () -> auditRecorder.record(eventOf(action, user).details(details).build(), actorOf(user)));
    }

    public AuthUser restoreUser(AuthUser user, String via, Supplier<AuthUser> work) {
        AuditCall auditCall = AuditCall.of(USER_RESTORE, user.getId(), Map.of(VIA.getKey(), via))
                .withRepeatedRefusalKey(ClientIp.current() + ":" + user.getId())
                .withTenantIdOf(_ -> user.getTenantId())
                .withActorOf(_ -> actorOf(user));
        return auditedMethodRunner.run(auditCall, work::get);
    }

    public void recordIdentityLink(AuthUser user, String provider) {
        record(SSO_IDENTITY_LINK, user, Map.of(PROVIDER.getKey(), provider));
    }

    public void recordLinkRefused(AuthUser user, String provider, BooleanSupplier linkedToAnotherUser) {
        tryToRecord(SSO_IDENTITY_LINK, () -> {
            if (linkedToAnotherUser.getAsBoolean()) {
                recordLinkNotWritten(user, provider, new ActionOutcome(REFUSED, IDENTITY_LINKED_TO_ANOTHER_USER));
            }
        });
    }

    public void recordLinkFailed(AuthUser user, String provider, Exception failure) {
        tryToRecord(SSO_IDENTITY_LINK, () -> recordLinkNotWritten(user, provider, UNEXPECTED_FAILURE));
    }

    private void recordLinkNotWritten(AuthUser user, String provider, ActionOutcome outcome) {
        AuditEntry entry = eventOf(SSO_IDENTITY_LINK, user)
                .outcome(outcome.outcome())
                .reason(outcome.reason())
                .details(Map.of(PROVIDER.getKey(), provider))
                .build();
        auditRecorder.recordOnce(entry, provider + ":" + user.getId(), auditRecorder.context(actorOf(user)), ONCE_WINDOW);
    }

    public void checkInvitation(AuthInvitation invitation, String providerEmail, Runnable check) {
        AuditCall refusalOnly = invitationAuditCall(invitation, providerEmail, false)
                .withCompare(false)
                .withStoreIf(_ -> false);
        auditedMethodRunner.runWithoutResult(refusalOnly, check);
    }

    private AuditCall invitationAuditCall(AuthInvitation invitation, String providerEmail, boolean agreeTerms) {
        Map<String, Object> details = new LinkedHashMap<>(providerEmailDetails(providerEmail, invitation.getEmail()));
        if (agreeTerms) {
            details.put(AGREE_TERMS.getKey(), true);
        }
        return AuditCall.of(INVITATION_ACCEPT, invitation.getId(), details)
                .withTenantIdOf(_ -> invitation.getTenantId())
                .withRepeatedRefusalKey(ClientIp.current() + ":" + invitation.getId())
                .withActorOf(joined -> joined == null
                        ? unprovenActor(invitation.getEmail())
                        : actorOf((AuthUser) joined));
    }

    private static Map<String, Object> providerEmailDetails(String providerEmail, String accountEmail) {
        String provider = normalized(dropIfTooLong(providerEmail));
        boolean sameAsAccount = provider == null || provider.equals(normalized(accountEmail));
        return sameAsAccount ? Map.of() : Map.of(PROVIDER_EMAIL.getKey(), provider);
    }

    public AuthUser acceptInvitation(AuthInvitation invitation, String providerEmail, boolean agreeTerms,
                                     Supplier<AuthUser> work) {
        return auditedMethodRunner.run(invitationAuditCall(invitation, providerEmail, agreeTerms), work::get);
    }

    public void recordTenantMove(AuthUser moved) {
        tryToRecord(USER_TENANT_MOVE, () -> {
            Map<String, AuditChange> changes = Map.of(STATUS.getKey(),
                    new AuditChange(ACTIVE.name(), moved.getStatus().name()));
            auditRecorder.record(eventOf(USER_TENANT_MOVE, moved).changes(changes).build(), actorOf(moved));
        });
    }

    public void recordProvisioningFailed(String tenantId, String email, String via, Exception failure) {
        tryToRecord(USER_CREATE, () -> {
            if (auditedMethodRunner.alreadyRecorded(failure)) {
                return;
            }
            String normalized = normalized(email);
            if (userRepository.findByEmailAndTenantIdAndStatus(normalized, tenantId, ACTIVE).isPresent()) {
                return;
            }
            AuditEntry entry = AuditEntry.builder()
                    .action(USER_CREATE)
                    .outcome(FAILURE)
                    .reason(UNEXPECTED_FAILURE_REASON)
                    .targetName(normalized)
                    .tenantId(tenantId)
                    .details(Map.of(VIA.getKey(), via))
                    .build();
            auditRecorder.record(entry, unprovenActor(email));
        });
    }

    public void recordRefused(AuditAction action, String typedEmail, String reason) {
        tryToRecord(action, () -> {
            AuditEntry entry = AuditEntry.builder()
                    .action(action)
                    .outcome(REFUSED)
                    .reason(reason)
                    .build();
            auditRecorder.recordOnce(entry, ClientIp.current() + ":" + reason,
                    auditRecorder.context(unprovenActor(emailShaped(typedEmail))), ONCE_WINDOW);
        });
    }

    public Tenant runAsRegistrationJob(String slot, Supplier<Tenant> work) {
        return auditRecorder.runAsSystemJob(slot, work::get);
    }

    public record Registered(Tenant tenant, AuthUser owner) {
    }

    public Tenant registerTenant(TenantRegistrationRequest request, Supplier<Registered> work) {
        AuditCall auditCall = AuditCall.of(TENANT_REGISTER, request.reservedTenantId())
                .withDetailsFromResult(registered -> registered == null
                        ? signupDetails(request.getTenantDomain())
                        : signupDetails(((Registered) registered).tenant()))
                .withCompare(false)
                .withTargetIdInResult(true)
                .withTargetIdFromResult(registered -> ((Registered) registered).tenant().getId())
                .withTargetNameOf(_ -> request.getTenantName())
                .withRepeatedRefusalKey(ClientIp.current())
                .withTenantIdOf(registered -> registered == null ? null : ((Registered) registered).tenant().getId())
                .withActorOf(registered -> registered == null
                        ? unprovenActor(request.getEmail())
                        : actorOf(((Registered) registered).owner()));
        return auditedMethodRunner.run(auditCall, work::get).tenant();
    }

    private static Map<String, Object> signupDetails(String tenantDomain) {
        return Map.of(DOMAIN.getKey(), tenantDomain.toLowerCase(Locale.ROOT));
    }

    private static Map<String, Object> signupDetails(Tenant registered) {
        return Map.of(DOMAIN.getKey(), registered.getDomain());
    }

    public Signup signup(String tenantName, String tenantDomain) {
        return new Signup(tenantName, tenantDomain);
    }

    public void recordByUnprovenEmail(AuditAction action, AuthUser user, String typedEmail) {
        tryToRecord(action, () -> auditRecorder.record(eventOf(action, user).build(),
                unprovenActor(typedEmail)));
    }

    public void recordVerificationMailSent(AuthUser owner) {
        record(AUTH_EMAIL_VERIFICATION_REQUEST, owner, Map.of());
    }

    public void recordVerificationMailFailed(AuthUser owner, Exception failure) {
        tryToRecord(AUTH_EMAIL_VERIFICATION_REQUEST, () -> auditRecorder.record(
                failureEventOf(AUTH_EMAIL_VERIFICATION_REQUEST, owner), actorOf(owner)));
    }

    public void recordFailedByUnprovenEmail(AuditAction action, AuthUser user, String typedEmail, Exception failure) {
        tryToRecord(action, () -> auditRecorder.recordOnce(failureEventOf(action, user), user.getId(),
                auditRecorder.context(unprovenActor(typedEmail)), ONCE_WINDOW));
    }

    private static AuditEntry failureEventOf(AuditAction action, AuthUser user) {
        return eventOf(action, user)
                .outcome(FAILURE)
                .reason(UNEXPECTED_FAILURE_REASON)
                .build();
    }

    public void recordPasswordResetRefused(AuthUser user, String typedEmail) {
        tryToRecord(AUTH_PASSWORD_RESET_REQUEST, () -> auditRecorder.record(
                eventOf(AUTH_PASSWORD_RESET_REQUEST, user).outcome(REFUSED).reason(PASSWORD_LOGIN_DISABLED.name()).build(),
                unprovenActor(typedEmail)));
    }

    public void changePassword(AuthUser user, Supplier<Integer> work) {
        AuditCall auditCall = AuditCall.of(AUTH_PASSWORD_CHANGE, user.getId())
                .withRepeatedRefusalKey(ClientIp.current() + ":" + user.getId())
                .withTenantIdOf(_ -> user.getTenantId())
                .withActorOf(_ -> actorOf(user))
                .withDetailsFromResult(revoked -> revoked == null
                        ? Map.of()
                        : Map.of(REVOKED_SESSIONS.getKey(), revoked));
        auditedMethodRunner.run(auditCall, work::get);
    }

    public void recordAppleTokenRevoked(AppleUserToken token, boolean revokedWithApple) {
        auditRecorder.record(appleTokenRevocationOf(token)
                .outcome(SUCCESS)
                .details(Map.of(REVOKED_WITH_APPLE.getKey(), revokedWithApple))
                .build());
        auditRecorder.failureResolved(USER_APPLE_TOKEN_REVOKE, token.getUserId());
    }

    private static AuditEntry.AuditEntryBuilder appleTokenRevocationOf(AppleUserToken token) {
        return AuditEntry.builder()
                .action(USER_APPLE_TOKEN_REVOKE)
                .targetId(token.getUserId())
                .tenantId(token.getTenantId());
    }

    public void recordAppleTokenRevokeFailed(AppleUserToken token) {
        auditRecorder.recordUnresolvedFailure(appleTokenRevocationOf(token)
                .outcome(FAILURE)
                .reason(UNEXPECTED_FAILURE_REASON)
                .build(), token.getUserId());
    }

    public AuditActor actorOf(AuthUser user) {
        if (auditRecorder.inSystemJob()) {
            return AuditActor.system();
        }
        List<String> roles = UserRole.effective(user.getRoles()).stream().map(UserRole::name).toList();
        return AuditActor.fromUser(user.getId(), user.getEmail(), roles, user.getTenantId(),
                tenantResolver.superTenantId());
    }

    public AuditActor unprovenActor(String email) {
        if (auditRecorder.inSystemJob()) {
            return AuditActor.system();
        }
        String usableEmail = normalized(dropIfTooLong(email));
        return AuditActor.fromUser(null, usableEmail, List.of(), null, tenantResolver.superTenantId());
    }

    public static String providerOf(Authentication authentication) {
        return Objects.requireNonNullElse(SsoAuthentication.registrationId(authentication), PASSWORD);
    }

    private static String servedTenantId() {
        String tenantId = TenantContext.getTenantId();
        return ONBOARDING_TENANT_ID.equals(tenantId) ? null : tenantId;
    }

    private static String kindOf(Exception refusal) {
        String type = ClassUtils.getShortName(refusal.getClass());
        return switch (refusal) {
            case ResponseStatusException answer -> type + answer.getStatusCode().value();
            case AuthFlowException flow -> type + flow.getCode();
            default -> type;
        };
    }

    private static String dropIfTooLong(String typed) {
        boolean usable = StringUtils.hasText(typed) && typed.codePointCount(0, typed.length()) <= MAX_EMAIL_LENGTH;
        return usable ? typed : null;
    }

    private static String emailShaped(String typed) {
        String trimmed = trimmedWithinEmailLength(typed);
        return trimmed != null && EMAIL.matcher(trimmed).matches() ? trimmed : null;
    }

    private static String trimmedWithinEmailLength(String typed) {
        return dropIfTooLong(typed == null ? null : typed.trim());
    }

    private static String normalized(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    private AuditScope declareParent(String eventId, String sessionId) {
        try {
            AuditContext context = auditRecorder.context();
            return auditRecorder.declareParent(
                    new AuditContext(context.actor(), inSession(context.requestInfo(), sessionId), eventId));
        } catch (RuntimeException e) {
            log.error("Sign-in not declared as the parent of the events recorded during it", e);
            return null;
        }
    }

    private static AuditRequestInfo inSession(AuditRequestInfo requestInfo, String sessionId) {
        return sessionId == null ? requestInfo : requestInfo.withSessionId(sessionId);
    }

    private AuthUser activeAccount(String email) {
        String tenantId = servedTenantId();
        if (email == null || tenantId == null) {
            return null;
        }
        return userRepository.findByEmailAndTenantIdAndStatus(normalized(email), tenantId, ACTIVE).orElse(null);
    }

    private ActionOutcome passwordFailureOutcome(AuthenticationException failure, AuthUser account) {
        if (failure.getCause() instanceof AuthFlowException refusal) {
            return new ActionOutcome(REFUSED, refusal.getCode().name());
        }
        if (failure instanceof LoginThrottledException) {
            return new ActionOutcome(REFUSED, TOO_MANY_ATTEMPTS);
        }
        if (!(failure instanceof BadCredentialsException)) {
            return outcomeResolver.ofFailure(failure);
        }
        if (account == null) {
            return new ActionOutcome(REFUSED, ACCOUNT_NOT_FOUND.name());
        }
        String reason = StringUtils.hasText(account.getPasswordHash()) ? WRONG_PASSWORD : PASSWORD_NOT_SET;
        return new ActionOutcome(REFUSED, reason);
    }

    private ActionOutcome webSsoFailureOutcome(Throwable failure, AuthErrorCode code) {
        ActionOutcome outcome = outcomeResolver.ofFailure(failure);
        if (outcome.outcome() != REFUSED) {
            return outcome;
        }
        boolean refusal = failure instanceof AuthFlowException || failure instanceof AuthenticationException
                || failure instanceof IllegalArgumentException;
        return refusal ? new ActionOutcome(REFUSED, code.name()) : UNEXPECTED_FAILURE;
    }

    private ActionOutcome mobileFailureOutcome(Throwable failure) {
        ActionOutcome outcome = outcomeResolver.ofFailure(failure);
        boolean refusal = failure instanceof AuthenticationException || failure instanceof ResponseStatusException;
        return refusal || outcome.outcome() != REFUSED ? outcome : UNEXPECTED_FAILURE;
    }

    private static AuditEntry.AuditEntryBuilder eventOf(AuditAction action, AuthUser user) {
        return AuditEntry.builder()
                .action(action)
                .outcome(SUCCESS)
                .targetId(user.getId())
                .tenantId(user.getTenantId());
    }

    private void tryToRecord(AuditAction action, Runnable recording) {
        if (!auditedMethodRunner.isEnabled()) {
            return;
        }
        try {
            recording.run();
        } catch (RuntimeException e) {
            log.error("Audit event {} not recorded", action.getName(), e);
        }
    }

    @RequiredArgsConstructor
    public final class Signup {

        private final String tenantName;
        private final String tenantDomain;
        @Setter
        private String email;
        @Setter
        private boolean registered;

        public void refused(Exception refusal) {
            tryToRecord(TENANT_REGISTER, () -> {
                if (registered || auditedMethodRunner.alreadyRecorded(refusal)) {
                    return;
                }
                ActionOutcome outcome = outcomeResolver.ofFailure(refusal);
                AuditEntry entry = AuditEntry.builder()
                        .action(TENANT_REGISTER)
                        .outcome(outcome.outcome())
                        .reason(outcome.reason())
                        .targetName(tenantName)
                        .details(signupDetails(tenantDomain))
                        .build();
                String key = ClientIp.current() + ":" + kindOf(refusal);
                auditRecorder.recordOnce(entry, key, auditRecorder.context(unprovenActor(email)), ONCE_WINDOW);
            });
        }
    }

    @RequiredArgsConstructor
    public class SignIn {

        private final String eventId;
        private final String provider;
        @Getter
        @Accessors(fluent = true)
        private final String sessionId;
        private String email;
        @Setter
        private AuthUser account;
        private boolean outsideTenants;

        public SignIn setEmail(String email) {
            this.email = StringUtils.hasText(email) ? email : null;
            return this;
        }

        public SignIn outsideTenants() {
            this.outsideTenants = true;
            return this;
        }

        public void succeeded(AuthUser user) {
            tryToRecord(AUTH_LOGIN, () -> recordSuccess(user));
        }

        public void succeededAs(String userId) {
            tryToRecord(AUTH_LOGIN, () -> userRepository.findById(userId).ifPresent(this::recordSuccess));
        }

        public void recordResult() {
            tryToRecord(AUTH_LOGIN, () -> {
                AuthUser signedIn = activeAccount(email);
                if (signedIn == null) {
                    recordFailure(null, new ActionOutcome(REFUSED, ACCOUNT_NOT_FOUND.name()), repeatedBy());
                    return;
                }
                recordSuccess(signedIn);
            });
        }

        public void failed(Throwable failure, AuthErrorCode code) {
            tryToRecord(AUTH_LOGIN_FAIL, () -> recordFailure(webSsoFailureOutcome(failure, code)));
        }

        public void failed(Throwable failure) {
            tryToRecord(AUTH_LOGIN_FAIL, () -> recordFailure(mobileFailureOutcome(failure)));
        }

        private void recordSuccess(AuthUser user) {
            Map<String, Object> details = new LinkedHashMap<>(Map.of(PROVIDER.getKey(), provider));
            details.putAll(providerEmailDetails(email, user.getEmail()));
            AuditEntry entry = eventOf(AUTH_LOGIN, user)
                    .id(eventId)
                    .details(details)
                    .build();
            auditRecorder.record(entry, contextOf(actorOf(user)));
        }

        private AuditContext contextOf(AuditActor actor) {
            return new AuditContext(actor, inSession(auditRecorder.requestInfo(), sessionId), null);
        }

        private void recordFailure(ActionOutcome outcome) {
            AuthUser target = Optional.ofNullable(account).orElseGet(() -> activeAccount(email));
            recordFailure(target, outcome, repeatedBy());
        }

        private String tenantOfRequest() {
            String tenantId = outsideTenants ? null : servedTenantId();
            return tenantId != null && tenantRepository.existsById(tenantId) ? tenantId : null;
        }

        private String repeatedBy() {
            return email == null ? ClientIp.current() : normalized(email);
        }

        private void recordFailure(AuthUser target, ActionOutcome outcome, String repeatedBy) {
            String tenantId = target == null ? tenantOfRequest() : target.getTenantId();
            AuditEntry entry = AuditEntry.builder()
                    .id(eventId)
                    .action(AUTH_LOGIN_FAIL)
                    .outcome(outcome.outcome())
                    .reason(outcome.reason())
                    .targetId(target == null ? null : target.getId())
                    .tenantId(tenantId)
                    .details(Map.of(PROVIDER.getKey(), provider))
                    .build();
            String key = String.join(":", provider, String.valueOf(repeatedBy), String.valueOf(outcome.reason()));
            auditRecorder.recordOnce(entry, key, contextOf(unprovenActor(email)), Duration.ofMinutes(1));
        }
    }

    /** Only for a sign-in that also creates child events. */
    public final class ParentSignIn extends SignIn implements AuditScope {

        private final AuditScope parentOfItsEvents;

        private ParentSignIn(String eventId, String provider, String sessionId, AuditScope parentOfItsEvents) {
            super(eventId, provider, sessionId);
            this.parentOfItsEvents = parentOfItsEvents;
        }

        @Override
        public void close() {
            PARENT_SIGN_IN.remove();
            if (parentOfItsEvents != null) {
                parentOfItsEvents.close();
            }
        }
    }
}
