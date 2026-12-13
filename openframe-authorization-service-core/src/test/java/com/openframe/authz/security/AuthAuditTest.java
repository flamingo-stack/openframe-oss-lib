package com.openframe.authz.security;

import com.openframe.audit.ActionOutcome;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditOutcomeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditScope;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.dto.TenantRegistrationRequest;
import com.openframe.authz.security.AuthAudit.ParentSignIn;
import com.openframe.authz.security.AuthAudit.Registered;
import com.openframe.authz.security.AuthAudit.SignIn;
import com.openframe.authz.security.AuthAudit.Signup;
import com.openframe.authz.service.auth.strategy.SsoProviderRegistry;
import com.openframe.core.exception.AuthErrorCode;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.data.document.auth.AppleUserToken;
import com.openframe.data.document.auth.AuthInvitation;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.tenant.TenantStatus;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.repository.auth.AuthUserRepository;
import com.openframe.data.repository.tenant.TenantRepository;
import com.openframe.data.service.AuditTenantResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.openframe.audit.AuditOutcomeResolver.UNEXPECTED_FAILURE_REASON;
import static com.openframe.authz.support.SsoTestFixtures.tenant;
import static com.openframe.core.exception.AuthErrorCode.ACCOUNT_ALREADY_LINKED;
import static com.openframe.core.exception.AuthErrorCode.ACCOUNT_BLOCKED;
import static com.openframe.core.exception.AuthErrorCode.ORGANIZATION_SSO_REQUIRED;
import static com.openframe.core.exception.AuthErrorCode.PASSWORD_LOGIN_DISABLED;
import static com.openframe.core.exception.AuthErrorCode.PROVIDER_ACCESS_DENIED;
import static com.openframe.core.exception.AuthErrorCode.SSO_LOGIN_FAILED;
import static com.openframe.data.document.audit.AuditAction.AUTH_EMAIL_VERIFICATION_REQUEST;
import static com.openframe.data.document.audit.AuditAction.AUTH_LOGIN;
import static com.openframe.data.document.audit.AuditAction.AUTH_LOGIN_FAIL;
import static com.openframe.data.document.audit.AuditAction.AUTH_PASSWORD_RESET_REQUEST;
import static com.openframe.data.document.audit.AuditAction.TENANT_REGISTER;
import static com.openframe.data.document.audit.AuditAction.USER_APPLE_TOKEN_REVOKE;
import static com.openframe.data.document.audit.AuditAction.USER_CREATE;
import static com.openframe.data.document.audit.AuditActorType.USER;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.user.UserStatus.ACTIVE;
import static com.openframe.data.document.user.UserStatus.DELETED;
import static com.openframe.data.model.audit.AuditConstants.ONCE_WINDOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@ExtendWith(MockitoExtension.class)
class AuthAuditTest {

    private static final Duration SIGN_IN_FAILURE_WINDOW = Duration.ofMinutes(1);
    private static final String IP = "203.0.113.7";
    private static final String TENANT = "tenant-1";
    private static final String PLATFORM = "platform-tenant";
    private static final String ADA_EMAIL = "ada@acme.com";
    private static final String LONGEST_ADDRESS = "a".repeat(245) + "@acme.com";
    private static final String TOO_LONG_ADDRESS = "a".repeat(246) + "@acme.com";
    private static final String REFRESH_TOKEN = "refresh-token-1";

    @Mock private AuditRecorder auditRecorder;
    @Mock private AuditOutcomeResolver outcomeResolver;
    @Mock private AuditTenantResolver tenantResolver;
    @Mock private AuthUserRepository userRepository;
    @Mock private TenantRepository tenantRepository;
    @Mock private SsoProviderRegistry ssoProviderRegistry;
    @Mock private OAuth2AuthorizationService authorizationService;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private AuditScope childrenScope;
    @InjectMocks private AuthAudit authAudit;

    @BeforeEach
    void requestFromOneAddress() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(IP);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
        TenantContext.clear();
    }

    @Test
    void passwordSignInFailed_paddedEmailInOtherLetterCase_namesTheAccount() {
        auditOnWithPlatformTenant();
        accountInTenant(ada());

        authAudit.passwordSignInFailed(" ".repeat(250) + "Ada@ACME.com ", wrongPassword());

        assertThat(failedSignIn().getTargetId()).isEqualTo("user-1");
        assertThat(actorOfFailedSignIn().email()).isEqualTo(ADA_EMAIL);
    }

    @ParameterizedTest
    @CsvSource(value = {"hash, WRONG_PASSWORD", "NULL, PASSWORD_NOT_SET"}, nullValues = "NULL")
    void passwordSignInFailed_badCredentialsOfAnAccount_tellsWhetherItHasAPassword(String passwordHash,
                                                                                    String reason) {
        auditOnWithPlatformTenant();
        AuthUser account = ada();
        account.setPasswordHash(passwordHash);
        accountInTenant(account);

        authAudit.passwordSignInFailed(ADA_EMAIL, wrongPassword());

        assertThat(failedSignIn())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(REFUSED, reason);
    }

    @ParameterizedTest
    @MethodSource("typedValuesAroundTheLongestAddress")
    void passwordSignInFailed_typedValue_keptAsActorAndKeyUpToTheLengthOfAnAddress(String typed, String email,
                                                                                    String key) {
        auditOnWithPlatformTenant();

        authAudit.passwordSignInFailed(typed, wrongPassword());

        assertThat(actorOfFailedSignIn().email()).isEqualTo(email);
        assertThat(keyOfFailedSignIn()).isEqualTo(key);
    }

    static Stream<Arguments> typedValuesAroundTheLongestAddress() {
        return Stream.of(
                Arguments.of(LONGEST_ADDRESS, LONGEST_ADDRESS, "password:" + LONGEST_ADDRESS + ":ACCOUNT_NOT_FOUND"),
                Arguments.of(TOO_LONG_ADDRESS, null, "password:203.0.113.7:ACCOUNT_NOT_FOUND"));
    }

    @Test
    void passwordSignInFailed_passwordTypedIntoTheEmailField_keepsItOutOfTheActorAndTheKey() {
        auditOnWithPlatformTenant();
        noAccountInTenant("stage2026funnel!abc");

        authAudit.passwordSignInFailed("Stage2026Funnel!Abc", wrongPassword());

        assertThat(actorOfFailedSignIn().email()).isNull();
        assertThat(keyOfFailedSignIn()).isEqualTo("password:203.0.113.7:ACCOUNT_NOT_FOUND");
    }

    @Test
    void passwordSignInFailed_accountEmailWithoutTheShapeOfAnAddress_keepsItAsActorAndKey() {
        auditOnWithPlatformTenant();
        accountInTenant(AuthUser.builder().id("user-2").tenantId(TENANT).email("ops@intranet").passwordHash("hash")
                .build());

        authAudit.passwordSignInFailed("ops@intranet", wrongPassword());

        assertThat(actorOfFailedSignIn().email()).isEqualTo("ops@intranet");
        assertThat(keyOfFailedSignIn()).isEqualTo("password:ops@intranet:WRONG_PASSWORD");
    }

    @ParameterizedTest
    @MethodSource("failuresOfAnUnknownEmail")
    void passwordSignInFailed_unknownEmail_keysByTheEmailOnlyWhenTheLimiterCountedIt(AuthenticationException failure,
                                                                                      String key) {
        auditOnWithPlatformTenant();
        noAccountInTenant("new@acme.com");

        authAudit.passwordSignInFailed("new@acme.com", failure);

        assertThat(keyOfFailedSignIn()).isEqualTo(key);
    }

    static Stream<Arguments> failuresOfAnUnknownEmail() {
        return Stream.of(
                Arguments.of(new BadCredentialsException("Bad credentials"), "password:new@acme.com:ACCOUNT_NOT_FOUND"),
                Arguments.of(new LoginThrottledException(), "password:203.0.113.7:TOO_MANY_ATTEMPTS"),
                Arguments.of(new InternalAuthenticationServiceException("Password sign-in is off",
                                new AuthFlowException(PASSWORD_LOGIN_DISABLED, "OpenFrame SSO is turned off")),
                        "password:203.0.113.7:PASSWORD_LOGIN_DISABLED"));
    }

    @Test
    void passwordSignInFailed_accountBlockedByTheLimiter_keysByTheAccountsEmail() {
        auditOnWithPlatformTenant();
        accountInTenant(ada());

        authAudit.passwordSignInFailed(ADA_EMAIL, new LoginThrottledException());

        assertThat(keyOfFailedSignIn()).isEqualTo("password:ada@acme.com:TOO_MANY_ATTEMPTS");
    }

    @Test
    void passwordSignInFailed_signInCouldNotBeChecked_recordsTheResolvedFailure() {
        auditOnWithPlatformTenant();
        InternalAuthenticationServiceException failure = new InternalAuthenticationServiceException(
                "Users not readable", new DataAccessResourceFailureException("Mongo down"));
        when(outcomeResolver.ofFailure(failure))
                .thenReturn(new ActionOutcome(FAILURE, UNEXPECTED_FAILURE_REASON));

        authAudit.passwordSignInFailed("new@acme.com", failure);

        assertThat(failedSignIn())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(FAILURE, UNEXPECTED_FAILURE_REASON);
    }

    @Test
    void failed_accountFoundByItsIdentityLink_actorIsTheProviderEmailAndTargetTheAccount() {
        auditOnWithPlatformTenant();
        AuthFlowException refusal = new AuthFlowException(ORGANIZATION_SSO_REQUIRED, "Use your organization's sign-in");
        when(outcomeResolver.ofFailure(refusal)).thenReturn(new ActionOutcome(REFUSED, "ORGANIZATION_SSO_REQUIRED"));
        SignIn signIn = authAudit.signIn("google").setEmail("Ada.Old@Acme.com");
        signIn.setAccount(AuthUser.builder().id("user-1").tenantId("tenant-a").email(ADA_EMAIL).build());

        signIn.failed(refusal, ORGANIZATION_SSO_REQUIRED);

        assertThat(failedSignIn())
                .extracting(AuditEntry::getTargetId, AuditEntry::getTenantId)
                .containsExactly("user-1", "tenant-a");
        assertThat(actorOfFailedSignIn().email()).isEqualTo("ada.old@acme.com");
    }

    @Test
    void failed_withoutAnEmail_keysByTheClientAddress() {
        auditOnWithPlatformTenant();

        authAudit.signIn("google").failed(cancelAtTheProvider(), PROVIDER_ACCESS_DENIED);

        assertThat(keyOfFailedSignIn()).isEqualTo("google:203.0.113.7:PROVIDER_ACCESS_DENIED");
    }

    @Test
    void failed_providerEmail_keysByTheEmailInLowerCase() {
        auditOnWithPlatformTenant();

        authAudit.signIn("google").setEmail("Ada.Old@Acme.com").failed(cancelAtTheProvider(),
                PROVIDER_ACCESS_DENIED);

        assertThat(keyOfFailedSignIn()).isEqualTo("google:ada.old@acme.com:PROVIDER_ACCESS_DENIED");
    }

    @Test
    void failed_providerEmailOfAnAccountInTheTenant_targetsThatAccount() {
        auditOnWithPlatformTenant();
        accountInTenant(ada());

        authAudit.signIn("google").setEmail("Ada@Acme.com").failed(cancelAtTheProvider(), PROVIDER_ACCESS_DENIED);

        assertThat(failedSignIn().getTargetId()).isEqualTo("user-1");
    }

    @ParameterizedTest
    @CsvSource(value = {"true, tenant-1", "false, NULL"}, nullValues = "NULL")
    void failed_noAccount_storesInTheRequestTenantOnlyWhenItExists(boolean exists, String tenantId) {
        auditOnWithPlatformTenant();
        TenantContext.setTenantId(TENANT);
        when(tenantRepository.existsById(TENANT)).thenReturn(exists);

        authAudit.signIn("google").failed(cancelAtTheProvider(), PROVIDER_ACCESS_DENIED);

        assertThat(failedSignIn().getTenantId()).isEqualTo(tenantId);
    }

    @Test
    void failed_signInOutsideTenants_storesInNoTenantWithoutReadingTheRequestTenant() {
        auditOnWithPlatformTenant();
        TenantContext.setTenantId(TENANT);
        IllegalArgumentException unknownProvider = new IllegalArgumentException("Unknown provider: nope");
        when(outcomeResolver.ofFailure(unknownProvider))
                .thenReturn(new ActionOutcome(REFUSED, "Unknown provider: nope"));

        authAudit.signIn("sso").outsideTenants().failed(unknownProvider, SSO_LOGIN_FAILED);

        assertThat(failedSignIn().getTenantId()).isNull();
        verifyNoInteractions(tenantRepository);
    }

    @ParameterizedTest
    @MethodSource("refusalsOfTheSignInFlow")
    void failed_refusalOfTheSignInFlow_storesTheCodeTheUserIsSentWith(Exception refusal, AuthErrorCode code,
                                                                       String reason) {
        auditOnWithPlatformTenant();
        when(outcomeResolver.ofFailure(refusal)).thenReturn(new ActionOutcome(REFUSED, refusal.getMessage()));

        authAudit.signIn("google").failed(refusal, code);

        assertThat(failedSignIn())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(REFUSED, reason);
    }

    static Stream<Arguments> refusalsOfTheSignInFlow() {
        return Stream.of(
                Arguments.of(new AuthFlowException(ACCOUNT_BLOCKED, "This OpenFrame account is blocked."),
                        ACCOUNT_BLOCKED, "ACCOUNT_BLOCKED"),
                Arguments.of(new OAuth2AuthenticationException(new OAuth2Error("access_denied"), "User cancelled"),
                        PROVIDER_ACCESS_DENIED, "PROVIDER_ACCESS_DENIED"),
                Arguments.of(new IllegalArgumentException("Unknown provider: nope"),
                        SSO_LOGIN_FAILED, "SSO_LOGIN_FAILED"));
    }

    @Test
    void failed_flowBreaksOnAnotherRefusedException_storesAFailureWithTheFixedReason() {
        auditOnWithPlatformTenant();
        IllegalStateException failure = new IllegalStateException("Duplicate identity link");
        when(outcomeResolver.ofFailure(failure)).thenReturn(new ActionOutcome(REFUSED, "Duplicate identity link"));

        authAudit.signIn("google").failed(failure, SSO_LOGIN_FAILED);

        assertThat(failedSignIn())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(FAILURE, UNEXPECTED_FAILURE_REASON);
    }

    @Test
    void failed_flowCouldNotReachTheProvider_keepsTheResolvedFailure() {
        auditOnWithPlatformTenant();
        OAuth2AuthenticationException failure = new OAuth2AuthenticationException(
                new OAuth2Error("invalid_token_response"));
        when(outcomeResolver.ofFailure(failure))
                .thenReturn(new ActionOutcome(FAILURE, UNEXPECTED_FAILURE_REASON));

        authAudit.signIn("google").failed(failure, SSO_LOGIN_FAILED);

        assertThat(failedSignIn())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(FAILURE, UNEXPECTED_FAILURE_REASON);
    }

    @ParameterizedTest
    @MethodSource("refusalsOfAGrant")
    void failed_refusalOfAGrant_keepsTheResolvedRefusal(Exception refusal, String reason) {
        auditOnWithPlatformTenant();
        when(outcomeResolver.ofFailure(refusal)).thenReturn(new ActionOutcome(REFUSED, reason));

        authAudit.signIn("signup-ticket").failed(refusal);

        assertThat(failedSignIn())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(REFUSED, reason);
    }

    static Stream<Arguments> refusalsOfAGrant() {
        return Stream.of(
                Arguments.of(new OAuth2AuthenticationException(new OAuth2Error("invalid_grant"),
                        "Unknown or expired signup ticket."), "Unknown or expired signup ticket."),
                Arguments.of(new ResponseStatusException(UNAUTHORIZED, "Invalid Apple identity token"),
                        "Invalid Apple identity token"));
    }

    @Test
    void failed_grantBreaksOnABadArgument_storesAFailureWithTheFixedReason() {
        auditOnWithPlatformTenant();
        IllegalArgumentException failure = new IllegalArgumentException("Invalid key spec");
        when(outcomeResolver.ofFailure(failure)).thenReturn(new ActionOutcome(REFUSED, "Invalid key spec"));

        authAudit.signIn("apple").failed(failure);

        assertThat(failedSignIn())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(FAILURE, UNEXPECTED_FAILURE_REASON);
    }

    @Test
    void recordResult_identityHasAnAccountInTheTenant_recordsTheSignIn() {
        auditOnWithPlatformTenant();
        accountInTenant(ada());

        authAudit.signIn("google").setEmail(ADA_EMAIL).recordResult();

        assertThat(recorded())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetId)
                .containsExactly(AUTH_LOGIN, SUCCESS, "user-1");
    }

    @Test
    void recordResult_identityHasNoAccountInTheTenant_recordsAccountNotFound() {
        auditOnWithPlatformTenant();
        noAccountInTenant(ADA_EMAIL);

        authAudit.signIn("google").setEmail(ADA_EMAIL).recordResult();

        assertThat(failedSignIn())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AUTH_LOGIN_FAIL, REFUSED, "ACCOUNT_NOT_FOUND");
    }

    @Test
    void succeeded_providerEmailOfAnotherAddress_storesItBesideTheProvider() {
        auditOnWithPlatformTenant();

        authAudit.signIn("google").setEmail("Ada.Old@Acme.com").succeeded(ada());

        assertThat(recorded().getDetails()).containsEntry("providerEmail", "ada.old@acme.com");
    }

    @Test
    void succeeded_providerEmailInOtherLetterCase_storesNoProviderEmail() {
        auditOnWithPlatformTenant();

        authAudit.signIn("google").setEmail("ADA@Acme.com").succeeded(ada());

        assertThat(recorded().getDetails()).doesNotContainKey("providerEmail");
    }

    @Test
    void ssoSignIn_supportedProviderTypedInCapitals_storesItsIdInLowerCase() {
        auditOnWithPlatformTenant();
        when(ssoProviderRegistry.isSupported("GOOGLE")).thenReturn(true);

        authAudit.ssoSignIn(" GOOGLE ").failed(cancelAtTheProvider(), PROVIDER_ACCESS_DENIED);

        assertThat(failedSignIn().getDetails()).containsEntry("provider", "google");
    }

    @Test
    void ssoSignIn_providerWeDoNotSupport_storesSso() {
        auditOnWithPlatformTenant();
        when(ssoProviderRegistry.isSupported("nope")).thenReturn(false);

        authAudit.ssoSignIn("nope").failed(cancelAtTheProvider(), PROVIDER_ACCESS_DENIED);

        assertThat(failedSignIn().getDetails()).containsEntry("provider", "sso");
    }

    @Test
    void startSignIn_signInRecordedThroughTheHandler_carriesTheIdAndSessionItsChildrenName() {
        auditOnWithPlatformTenant();
        AuditRequestInfo browser = new AuditRequestInfo(IP, "Safari", "request-1", "browser-session");
        when(auditRecorder.context()).thenReturn(new AuditContext(AuditActor.system(), browser, null));
        when(auditRecorder.requestInfo()).thenReturn(browser);

        try (ParentSignIn _ = authAudit.startSignIn("apple", "mobile-session")) {
            authAudit.signIn("apple").succeeded(ada());
        }

        ArgumentCaptor<AuditContext> declared = ArgumentCaptor.forClass(AuditContext.class);
        verify(auditRecorder).declareParent(declared.capture());
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        ArgumentCaptor<AuditContext> stored = ArgumentCaptor.forClass(AuditContext.class);
        verify(auditRecorder).record(entry.capture(), stored.capture());
        assertThat(declared.getValue())
                .extracting(AuditContext::parentEventId, context -> context.requestInfo().sessionId())
                .containsExactly(entry.getValue().getId(), "mobile-session");
        assertThat(stored.getValue().requestInfo().sessionId()).isEqualTo("mobile-session");
    }

    @Test
    void close_signInEnded_nextSignInOfTheThreadIsANewOne() {
        auditOnWithPlatformTenant();
        authAudit.startSignIn("apple").close();

        authAudit.signIn("google").failed(cancelAtTheProvider(), PROVIDER_ACCESS_DENIED);

        assertThat(failedSignIn().getDetails()).containsEntry("provider", "google");
    }

    @Test
    void close_signInEnded_closesTheScopeOfTheEventsRecordedDuringIt() {
        auditOn();
        when(auditRecorder.context()).thenReturn(new AuditContext(AuditActor.system(), null, null));
        when(auditRecorder.declareParent(any(AuditContext.class))).thenReturn(childrenScope);

        authAudit.startSignIn("apple").close();

        verify(childrenScope).close();
    }

    @Test
    void sessionEndedBy_refreshTokenNoLongerLive_endsNoSession() {
        auditOn();
        when(authorizationService.findByToken(REFRESH_TOKEN, OAuth2TokenType.REFRESH_TOKEN)).thenReturn(session(true));

        assertThat(authAudit.sessionEndedBy(REFRESH_TOKEN)).isEmpty();
        verifyNoInteractions(userRepository);
    }

    @Test
    void sessionEndedBy_userOfTheTokenDeleted_endsNoSession() {
        auditOn();
        when(authorizationService.findByToken(REFRESH_TOKEN, OAuth2TokenType.REFRESH_TOKEN)).thenReturn(session(false));
        AuthUser deleted = ada();
        deleted.setStatus(DELETED);
        when(userRepository.findById("user-1")).thenReturn(Optional.of(deleted));

        assertThat(authAudit.sessionEndedBy(REFRESH_TOKEN)).isEmpty();
    }

    @Test
    void recordLinkRefused_identityBoundToAnotherUser_refusesOncePerAccountAndProvider() {
        auditOnWithPlatformTenant();

        authAudit.recordLinkRefused(ada(), "google", () -> true);

        assertThat(recordedOnce())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(REFUSED, "IDENTITY_LINKED_TO_ANOTHER_USER");
        assertThat(keyRecordedOnce()).isEqualTo("google:user-1");
    }

    @Test
    void recordLinkRefused_identityBoundToThisSameUser_recordsNothing() {
        auditOn();

        authAudit.recordLinkRefused(ada(), "google", () -> false);

        verifyNothingRecorded();
    }

    @Test
    void recordLinkFailed_linkNotWritten_storesAFailureWithTheFixedReason() {
        auditOnWithPlatformTenant();

        authAudit.recordLinkFailed(ada(), "google", new DataAccessResourceFailureException("Mongo down"));

        assertThat(recordedOnce())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(FAILURE, UNEXPECTED_FAILURE_REASON);
    }

    @Test
    void recordProvisioningFailed_failureTheRunnerStored_recordsNothing() {
        auditOn();
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("Mongo down");
        when(auditedMethodRunner.alreadyRecorded(failure)).thenReturn(true);

        authAudit.recordProvisioningFailed(TENANT, "New.User@Acme.com", "google", failure);

        verifyNothingRecorded();
    }

    @Test
    void recordProvisioningFailed_accountActiveAfterwards_recordsNothing() {
        auditOn();
        DuplicateKeyException failure = new DuplicateKeyException("E11000 duplicate key");
        when(auditedMethodRunner.alreadyRecorded(failure)).thenReturn(false);
        when(userRepository.findByEmailAndTenantIdAndStatus("new.user@acme.com", TENANT, ACTIVE))
                .thenReturn(Optional.of(AuthUser.builder().id("user-3").tenantId(TENANT).email("new.user@acme.com")
                        .build()));

        authAudit.recordProvisioningFailed(TENANT, "New.User@Acme.com", "google", failure);

        verifyNothingRecorded();
    }

    @Test
    void recordProvisioningFailed_noAccountAfterwards_storesAFailureUnderTheEmailInLowerCase() {
        auditOnWithPlatformTenant();
        DuplicateKeyException failure = new DuplicateKeyException("E11000 duplicate key");
        when(auditedMethodRunner.alreadyRecorded(failure)).thenReturn(false);
        when(userRepository.findByEmailAndTenantIdAndStatus("new.user@acme.com", TENANT, ACTIVE))
                .thenReturn(Optional.empty());

        authAudit.recordProvisioningFailed(TENANT, "New.User@Acme.com", "google", failure);

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        ArgumentCaptor<AuditActor> actor = ArgumentCaptor.forClass(AuditActor.class);
        verify(auditRecorder).record(entry.capture(), actor.capture());
        assertThat(entry.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetName)
                .containsExactly(USER_CREATE, FAILURE, UNEXPECTED_FAILURE_REASON, "new.user@acme.com");
        assertThat(actor.getValue().email()).isEqualTo("new.user@acme.com");
    }

    @Test
    void recordFailedByUnprovenEmail_mailNotSent_storesAFailureWithTheFixedReasonOncePerAccount() {
        auditOnWithPlatformTenant();

        authAudit.recordFailedByUnprovenEmail(AUTH_PASSWORD_RESET_REQUEST, ada(), ADA_EMAIL,
                new IllegalStateException("HubSpot API error: status=503"));

        assertThat(recordedOnce())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::getTargetId)
                .containsExactly(FAILURE, UNEXPECTED_FAILURE_REASON, "user-1");
        assertThat(keyRecordedOnce()).isEqualTo("user-1");
    }

    @Test
    void recordVerificationMailFailed_mailNotSent_storesAFailureWithTheFixedReason() {
        auditOnWithPlatformTenant();

        authAudit.recordVerificationMailFailed(ada(), new IllegalStateException("HubSpot API error: status=503"));

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).record(entry.capture(), any(AuditActor.class));
        assertThat(entry.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetId)
                .containsExactly(AUTH_EMAIL_VERIFICATION_REQUEST, FAILURE, UNEXPECTED_FAILURE_REASON, "user-1");
    }

    @ParameterizedTest
    @MethodSource("typedEmails")
    void recordRefused_typedValue_keptAsTheActorsEmailOnlyWhenItIsAnAddress(String typed, String email) {
        auditOnWithPlatformTenant();
        contextCarriesTheActor();

        authAudit.recordRefused(AUTH_PASSWORD_RESET_REQUEST, typed, "ACCOUNT_NOT_FOUND");

        assertThat(actorRecordedOnce().email()).isEqualTo(email);
    }

    static Stream<Arguments> typedEmails() {
        return Stream.of(
                Arguments.of(" Ada@Acme.com ", "ada@acme.com"),
                Arguments.of("Stage2026Funnel!Abc", null),
                Arguments.of(LONGEST_ADDRESS, LONGEST_ADDRESS));
    }

    @Test
    void recordRefused_strangerOnACustomersAddress_storesInNoTenant() {
        auditOnWithPlatformTenant();
        contextCarriesTheActor();
        TenantContext.setTenantId(TENANT);

        authAudit.recordRefused(AUTH_PASSWORD_RESET_REQUEST, ADA_EMAIL, "ACCOUNT_NOT_FOUND");

        assertThat(recordedOnce().getTenantId()).isNull();
        assertThat(actorRecordedOnce().tokenTenantId()).isNull();
    }

    @Test
    void recordRefused_strangerOnThePlatformAddress_isAUserNotStaff() {
        auditOnWithPlatformTenant();
        contextCarriesTheActor();
        TenantContext.setTenantId(PLATFORM);

        authAudit.recordRefused(AUTH_PASSWORD_RESET_REQUEST, ADA_EMAIL, "ACCOUNT_NOT_FOUND");

        assertThat(actorRecordedOnce().type()).isEqualTo(USER);
    }

    @Test
    void recordRefused_sameReasonFromOneAddress_keysByTheAddressAndTheReason() {
        auditOnWithPlatformTenant();

        authAudit.recordRefused(AUTH_PASSWORD_RESET_REQUEST, ADA_EMAIL, "ACCOUNT_NOT_FOUND");

        assertThat(keyRecordedOnce()).isEqualTo("203.0.113.7:ACCOUNT_NOT_FOUND");
    }

    @Test
    void refused_afterTheSignupRegistered_recordsNothing() {
        auditOn();
        Signup signup = authAudit.signup("Acme", "acme.com");
        signup.setRegistered(true);

        signup.refused(new ResponseStatusException(CONFLICT, "Signup session expired. Please sign in again."));

        verifyNoInteractions(outcomeResolver);
        verifyNothingRecorded();
    }

    @Test
    void refused_refusalTheRunnerStored_recordsNothing() {
        auditOn();
        IllegalStateException refusal = new IllegalStateException("This domain is already taken");
        when(auditedMethodRunner.alreadyRecorded(refusal)).thenReturn(true);

        authAudit.signup("Acme", "acme.com").refused(refusal);

        verifyNoInteractions(outcomeResolver);
        verifyNothingRecorded();
    }

    @ParameterizedTest
    @MethodSource("refusalsOfASignup")
    void refused_refusalBeforeTheSignup_keysByTheAddressAndTheKindOfRefusal(Exception refusal, String key) {
        auditOnWithPlatformTenant();
        when(outcomeResolver.ofFailure(refusal)).thenReturn(new ActionOutcome(REFUSED, refusal.getMessage()));

        authAudit.signup("Acme", "acme.com").refused(refusal);

        assertThat(keyRecordedOnce()).isEqualTo(key);
    }

    static Stream<Arguments> refusalsOfASignup() {
        return Stream.of(
                Arguments.of(new ResponseStatusException(CONFLICT, "Signup session expired. Please sign in again."),
                        "203.0.113.7:ResponseStatusException409"),
                Arguments.of(new AuthFlowException(ACCOUNT_ALREADY_LINKED, "This identity already has an account"),
                        "203.0.113.7:AuthFlowExceptionACCOUNT_ALREADY_LINKED"),
                Arguments.of(new IllegalStateException("Email addresses from spam.example cannot be used"),
                        "203.0.113.7:IllegalStateException"));
    }

    @Test
    void refused_refusalBeforeTheSignup_storesTheTypedNameDomainAndEmail() {
        auditOnWithPlatformTenant();
        contextCarriesTheActor();
        ResponseStatusException refusal = new ResponseStatusException(CONFLICT,
                "Signup session expired. Please sign in again.");
        when(outcomeResolver.ofFailure(refusal))
                .thenReturn(new ActionOutcome(REFUSED, "Signup session expired. Please sign in again."));
        Signup signup = authAudit.signup("Acme", "Acme.COM");
        signup.setEmail("Owner@Acme.com");

        signup.refused(refusal);

        assertThat(recordedOnce())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetName, AuditEntry::getDetails)
                .containsExactly(TENANT_REGISTER, REFUSED, "Signup session expired. Please sign in again.", "Acme",
                        Map.of("domain", "acme.com"));
        assertThat(actorRecordedOnce().email()).isEqualTo("owner@acme.com");
    }

    @ParameterizedTest
    @MethodSource("providerEmails")
    void acceptInvitation_providerEmail_storedOnlyWhenNotTheInvitedAddress(String providerEmail,
                                                                           Map<String, Object> details) {
        AuthInvitation invitation = AuthInvitation.builder().id("inv-1").tenantId("target").email(ADA_EMAIL).build();

        authAudit.acceptInvitation(invitation, providerEmail, false, () -> null);

        assertThat(auditedCall().detailsFromResult().apply(null)).isEqualTo(details);
    }

    @Test
    void acceptInvitation_refusedUnderAnotherIdentity_actorIsTheInvitedEmailWithNoId() {
        when(tenantResolver.superTenantId()).thenReturn(PLATFORM);

        assertThat(refusedAccept().actorOf().apply(null))
                .extracting(AuditActor::id, AuditActor::email)
                .containsExactly(null, "invitee@acme.com");
    }

    @Test
    void acceptInvitation_refused_refusalIsStoredInTheInvitingTenant() {
        assertThat(refusedAccept().tenantIdOf().apply(null)).isEqualTo("target");
    }

    @Test
    void acceptInvitation_refused_refusalIsCountedPerClientAddressAndInvitation() {
        assertThat(refusedAccept().repeatedRefusalKey()).isEqualTo("203.0.113.7:inv-1");
    }

    static Stream<Arguments> providerEmails() {
        return Stream.of(
                Arguments.of("Ada@ACME.com", Map.of()),
                Arguments.of("Ada.Old@Acme.com", Map.of("providerEmail", "ada.old@acme.com")));
    }

    @Test
    void restoreUser_refusedRestore_keysByTheAddressAndTheAccount() {
        authAudit.restoreUser(ada(), "google", () -> null);

        assertThat(auditedCall().repeatedRefusalKey()).isEqualTo("203.0.113.7:user-1");
    }

    @Test
    void registerTenant_refused_eventNamesNoTenant() {
        assertThat(registration().tenantIdOf().apply(null)).isNull();
    }

    @Test
    void registerTenant_refused_actorIsTheTypedEmailWithNoId() {
        when(tenantResolver.superTenantId()).thenReturn(PLATFORM);

        assertThat(registration().actorOf().apply(null))
                .extracting(AuditActor::id, AuditActor::email)
                .containsExactly(null, "owner@acme.com");
    }

    @Test
    void registerTenant_refused_targetNameIsTheTypedTenantName() {
        assertThat(registration().targetNameOf().apply(null)).isEqualTo("Acme Corp");
    }

    @Test
    void registerTenant_refused_domainIsTheTypedOne() {
        assertThat(registration().detailsFromResult().apply(null)).containsEntry("domain", "acme-hq");
    }

    @Test
    void registerTenant_refused_repeatsAreCountedPerClientAddress() {
        assertThat(registration().repeatedRefusalKey()).isEqualTo("203.0.113.7");
    }

    @Test
    void registerTenant_registered_domainIsTheSavedTenants() {
        Registered registered = new Registered(tenant("reserved-id", TenantStatus.ACTIVE), ada());

        assertThat(registration().detailsFromResult().apply(registered))
                .containsEntry("domain", "reserved-id.example.com");
    }

    @Test
    void changePassword_passwordLoginTurnedOffAfterTheMail_refusalCountedPerClientAddressAndAccount() {
        authAudit.changePassword(ada(), () -> null);

        assertThat(auditedCall().repeatedRefusalKey()).isEqualTo("203.0.113.7:user-1");
    }

    @Test
    void changePassword_changeRefusedOrFailed_detailsHoldNoRevokedSessions() {
        authAudit.changePassword(ada(), () -> null);

        assertThat(auditedCall().detailsFromResult().apply(null)).isEmpty();
    }

    @Test
    void changePassword_changed_detailsCountTheRevokedSessions() {
        authAudit.changePassword(ada(), () -> null);

        assertThat(auditedCall().detailsFromResult().apply(2)).containsEntry("revokedSessions", 2);
    }

    @Test
    void recordAppleTokenRevoked_appleNotConfigured_recordsTokenDroppedUnrevoked() {
        authAudit.recordAppleTokenRevoked(appleToken(), false);

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).record(entry.capture());
        assertThat(entry.getValue().getDetails()).containsEntry("revokedWithApple", false);
    }

    @Test
    void recordAppleTokenRevoked_tokenDropped_resolvesStoredFailureOfThatUser() {
        authAudit.recordAppleTokenRevoked(appleToken(), false);

        verify(auditRecorder).failureResolved(USER_APPLE_TOKEN_REVOKE, "u-1");
    }

    @Test
    void recordAppleTokenRevokeFailed_appleKeySetupBroken_recordsFailureNamedByExceptionClass() {
        authAudit.recordAppleTokenRevokeFailed(appleToken());

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).recordUnresolvedFailure(entry.capture(), eq("u-1"));
        assertThat(entry.getValue())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(FAILURE, UNEXPECTED_FAILURE_REASON);
    }

    @Test
    void actorOf_insideASystemJob_isTheSystem() {
        when(auditRecorder.inSystemJob()).thenReturn(true);

        assertThat(authAudit.actorOf(ada())).isEqualTo(AuditActor.system());
    }

    @Test
    void unprovenActor_insideASystemJob_isTheSystem() {
        when(auditRecorder.inSystemJob()).thenReturn(true);

        assertThat(authAudit.unprovenActor("owner@pr-1.example.com")).isEqualTo(AuditActor.system());
    }

    @Test
    void unprovenActor_emailLongerThanAnAddress_leavesItOut() {
        when(tenantResolver.superTenantId()).thenReturn(PLATFORM);

        assertThat(authAudit.unprovenActor(TOO_LONG_ADDRESS).email()).isNull();
    }

    private void auditOn() {
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
    }

    private void auditOnWithPlatformTenant() {
        auditOn();
        when(tenantResolver.superTenantId()).thenReturn(PLATFORM);
    }

    private void contextCarriesTheActor() {
        when(auditRecorder.context(any(AuditActor.class)))
                .thenAnswer(call -> new AuditContext(call.getArgument(0), null, null));
    }

    private void accountInTenant(AuthUser account) {
        TenantContext.setTenantId(TENANT);
        when(userRepository.findByEmailAndTenantIdAndStatus(account.getEmail(), TENANT, ACTIVE))
                .thenReturn(Optional.of(account));
    }

    private void noAccountInTenant(String email) {
        TenantContext.setTenantId(TENANT);
        when(userRepository.findByEmailAndTenantIdAndStatus(email, TENANT, ACTIVE)).thenReturn(Optional.empty());
    }

    private OAuth2AuthenticationException cancelAtTheProvider() {
        OAuth2AuthenticationException cancel = new OAuth2AuthenticationException(new OAuth2Error("access_denied"));
        when(outcomeResolver.ofFailure(cancel)).thenReturn(new ActionOutcome(REFUSED, "access_denied"));
        return cancel;
    }

    private static BadCredentialsException wrongPassword() {
        return new BadCredentialsException("Bad credentials");
    }

    private static AuthUser ada() {
        return AuthUser.builder().id("user-1").tenantId(TENANT).email(ADA_EMAIL).passwordHash("hash").build();
    }

    private static OAuth2Authorization session(boolean refreshTokenRevoked) {
        Instant issued = Instant.parse("2026-11-28T09:00:00Z");
        Instant expires = Instant.parse("2126-11-28T09:00:00Z");
        RegisteredClient gateway = RegisteredClient.withId("gateway-id").clientId("gateway")
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .build();
        OAuth2AccessToken access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-token-1",
                issued, expires);
        return OAuth2Authorization.withRegisteredClient(gateway)
                .id("authorization-1")
                .principalName(ADA_EMAIL)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .token(access, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME,
                        Map.of("userId", "user-1")))
                .token(new OAuth2RefreshToken(REFRESH_TOKEN, issued, expires),
                        metadata -> metadata.put(OAuth2Authorization.Token.INVALIDATED_METADATA_NAME,
                                refreshTokenRevoked))
                .build();
    }

    private AuditCall refusedAccept() {
        AuthInvitation invitation = AuthInvitation.builder().id("inv-1").tenantId("target").email("invitee@acme.com")
                .build();

        authAudit.acceptInvitation(invitation, "b@other.com", false, () -> null);
        return auditedCall();
    }

    private AuditCall registration() {
        TenantRegistrationRequest typed = TenantRegistrationRequest.builder()
                .email("Owner@Acme.com").tenantName("Acme Corp").tenantDomain("ACME-HQ").build();
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenReturn(new Registered(tenant("reserved-id", TenantStatus.ACTIVE), ada()));

        authAudit.registerTenant(typed, () -> null);
        return auditedCall();
    }

    private AuditCall auditedCall() {
        ArgumentCaptor<AuditCall> call = ArgumentCaptor.forClass(AuditCall.class);
        verify(auditedMethodRunner).run(call.capture(), any());
        return call.getValue();
    }

    private static AppleUserToken appleToken() {
        return AppleUserToken.builder().tenantId("t").userId("u-1").build();
    }

    private void verifyNothingRecorded() {
        verifyNoInteractions(auditRecorder);
    }

    private AuditEntry recorded() {
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).record(entry.capture(), any(AuditContext.class));
        return entry.getValue();
    }

    private AuditEntry recordedOnce() {
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).recordOnce(entry.capture(), anyString(), any(), eq(ONCE_WINDOW));
        return entry.getValue();
    }

    private String keyRecordedOnce() {
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).recordOnce(any(AuditEntry.class), key.capture(), any(), eq(ONCE_WINDOW));
        return key.getValue();
    }

    private AuditActor actorRecordedOnce() {
        ArgumentCaptor<AuditContext> context = ArgumentCaptor.forClass(AuditContext.class);
        verify(auditRecorder).recordOnce(any(AuditEntry.class), anyString(), context.capture(), eq(ONCE_WINDOW));
        return context.getValue().actor();
    }

    private AuditEntry failedSignIn() {
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).recordOnce(entry.capture(), anyString(), any(), eq(SIGN_IN_FAILURE_WINDOW));
        return entry.getValue();
    }

    private String keyOfFailedSignIn() {
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).recordOnce(any(AuditEntry.class), key.capture(), any(), eq(SIGN_IN_FAILURE_WINDOW));
        return key.getValue();
    }

    private AuditActor actorOfFailedSignIn() {
        ArgumentCaptor<AuditContext> context = ArgumentCaptor.forClass(AuditContext.class);
        verify(auditRecorder).recordOnce(any(AuditEntry.class), anyString(), context.capture(),
                eq(SIGN_IN_FAILURE_WINDOW));
        return context.getValue().actor();
    }
}
