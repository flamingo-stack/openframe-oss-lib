package com.openframe.authz.controller;

 import com.openframe.authz.dto.Touchpoint;
import com.openframe.authz.dto.Visit;
import com.openframe.authz.dto.SsoLoginInitRequest;
import com.openframe.authz.dto.TenantRegistrationRequest;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.AuthAudit.SignIn;
import com.openframe.authz.security.AuthAudit.Signup;
import com.openframe.authz.security.SsoCookieCodec;
import com.openframe.authz.security.SsoFlowCookies;
import com.openframe.authz.security.SsoLoginCookiePayload;
import com.openframe.authz.security.SsoRegistrationConstants;
import com.openframe.authz.service.sso.SignupTicketService;
import com.openframe.authz.service.sso.SignupTicketService.PendingSignup;
import com.openframe.authz.service.sso.SsoAlreadyLinkedException;
import com.openframe.authz.service.sso.SsoAuthorizeData;
import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.service.sso.SsoLoginService;
import com.openframe.authz.service.tenant.TenantRegistrationService;
import com.openframe.authz.support.BindingOnlyValidator;
import com.openframe.authz.web.AuthErrorResponder;
import com.openframe.core.constants.SsoFlowCookieNames;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.data.document.auth.SsoIdentity;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.tenant.TenantStatus;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

import static com.openframe.authz.support.ServletTestSupport.bind;
import static com.openframe.authz.support.ServletTestSupport.unbind;
import static com.openframe.authz.support.SsoTestFixtures.authentication;
import static com.openframe.authz.support.SsoTestFixtures.cookieCodec;
import static com.openframe.authz.support.SsoTestFixtures.inTenMinutes;
import static com.openframe.authz.support.SsoTestFixtures.oidcUser;
import static com.openframe.authz.support.SsoTestFixtures.tenant;
import static com.openframe.core.exception.AuthErrorCode.REGISTRATION_FAILED;
import static com.openframe.core.exception.AuthErrorCode.SSO_LOGIN_FAILED;
import static com.openframe.core.exception.AuthErrorCode.SSO_SESSION_EXPIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class SsoLoginControllerTest {

    @Mock
    private SsoLoginService ssoLoginService;
    @Mock
    private SignupTicketService signupTicketService;
    @Mock
    private SsoIdentityService ssoIdentityService;
    @Mock
    private TenantRegistrationService registrationService;
    @Mock
    private AuthErrorResponder authErrorResponder;
    @Mock
    private AuthAudit authAudit;

    private final SsoCookieCodec codec = cookieCodec();
    private SsoLoginController controller;
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final Authentication session = authentication("google", oidcUser(Map.of(
            "email", "Founder@NewCo.com", "email_verified", true, "given_name", "Fo", "family_name", "Under")));

    @BeforeEach
    void setUp() {
        controller = new SsoLoginController(ssoLoginService, signupTicketService, ssoIdentityService,
                new SsoFlowCookies("Lax"), codec, registrationService, authErrorResponder, authAudit);
        lenient().when(authAudit.signup(any(), any())).thenReturn(mock(Signup.class));
    }

    @AfterEach
    void tearDown() {
        unbind();
    }

    private MockHttpServletRequest withLoginCookie() {
        MockHttpServletRequest request = bind(new MockHttpServletRequest("GET", "/oauth/login/sso/complete"));
        request.setCookies(loginCookie());
        request.getSession(true).setAttribute(SsoRegistrationConstants.SESSION_ATTR_LOGIN_PENDING_STATE, "s");
        return request;
    }

    private Cookie loginCookie() {
        return new Cookie(SsoFlowCookieNames.OF_SSO_LOGIN, codec.encodeLogin(
                new SsoLoginCookiePayload("s", "google", "/start", false, 1L, inTenMinutes())));
    }

    private static void assertStatus(Runnable call, HttpStatus status) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }

    @Test
    void shouldStartLoginWithFreshFlowCookieAndProviderRedirect() throws Exception {
        MockHttpServletRequest request = bind(new MockHttpServletRequest("GET", "/oauth/login/sso"));
        when(ssoLoginService.startLogin(any())).thenReturn(
                new SsoAuthorizeData("cookie-value", 600, "google", "state", "/oauth2/authorization/google?tenant=sso-onboarding"));

        controller.startSsoLogin(new com.openframe.authz.dto.SsoLoginInitRequest(), request, response);

        assertThat(response.getStatus()).isEqualTo(303);
        assertThat(response.getHeader("Location")).endsWith("/oauth2/authorization/google?tenant=sso-onboarding");
        assertThat(response.getHeaders("Set-Cookie")).anyMatch(h -> h.startsWith("of_sso_login=cookie-value"));
        assertThat(response.getCookies()).filteredOn(c -> c.getMaxAge() == 0).extracting(Cookie::getName)
                .containsExactly(SsoFlowCookieNames.OF_SSO_INVITE);
    }

    @Test
    void startSsoLogin_startRefused_recordsFailedSignInOfTypedProviderOutsideTenants() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        SsoLoginInitRequest initRequest = new SsoLoginInitRequest("nope", null, false);
        IllegalArgumentException refusal = new IllegalArgumentException("SSO provider not configured");
        when(ssoLoginService.startLogin(initRequest)).thenThrow(refusal);
        SignIn typedProviderSignIn = mock(SignIn.class);
        SignIn signInOutsideTenants = mock(SignIn.class);
        when(authAudit.ssoSignIn("nope")).thenReturn(typedProviderSignIn);
        when(typedProviderSignIn.outsideTenants()).thenReturn(signInOutsideTenants);

        controller.startSsoLogin(initRequest, request, response);

        verify(authErrorResponder).sendSignInFailure(response, request, "sso-login-init", refusal, SSO_LOGIN_FAILED,
                signInOutsideTenants);
    }

    @Test
    void shouldDescribePendingIdentityFromSessionOrTicket() {
        when(signupTicketService.peek("tk")).thenReturn(Optional.of(
                new PendingSignup("m@x.com", "M", "X", "apple", true, "a-1", null, null, null)));

        assertThat(controller.pendingSsoIdentity(null, session, withLoginCookie()).email()).isEqualTo("Founder@NewCo.com");
        assertThat(controller.pendingSsoIdentity("tk", null, bind(new MockHttpServletRequest())).provider()).isEqualTo("apple");
    }

    @Test
    void shouldAnswerConflictForExpiredPendingIdentity() {
        when(signupTicketService.peek("gone")).thenReturn(Optional.empty());

        assertStatus(() -> controller.pendingSsoIdentity("gone", null, bind(new MockHttpServletRequest())), HttpStatus.CONFLICT);
        assertStatus(() -> controller.pendingSsoIdentity(null, session, bind(new MockHttpServletRequest())), HttpStatus.CONFLICT);
        assertStatus(() -> controller.pendingSsoIdentity(null, null, withLoginCookie()), HttpStatus.CONFLICT);
    }

    @Test
    void pendingSsoIdentity_ticketFound_describesTicketIdentity() {
        ticketPeeks(new PendingSignup("founder@newco.com", "Fo", "Under", "apple", true, "a-1", null, null, null));

        assertThat(controller.pendingSsoIdentity("tk", null, new MockHttpServletRequest()))
                .isEqualTo(new SsoLoginController.PendingSsoIdentity("founder@newco.com", "Fo", "Under", "apple"));
    }

    @Test
    void pendingSsoIdentity_withoutTicket_describesSessionIdentity() {
        assertThat(controller.pendingSsoIdentity(null, session, withLoginCookie()))
                .isEqualTo(new SsoLoginController.PendingSsoIdentity("Founder@NewCo.com", "Fo", "Under", "google"));
    }

    @Test
    void shouldRegisterTenantFromSessionIdentityAndContinue() throws Exception {
        when(registrationService.registerTenant(any())).thenReturn(tenant("newco", TenantStatus.ACTIVE));
        when(authAudit.signIn("google")).thenReturn(mock(SignIn.class, Answers.RETURNS_SELF));

        controller.completeSsoRegistration("NewCo", "NEWCO", null, session, withLoginCookie(), response);

        ArgumentCaptor<TenantRegistrationRequest> reg = ArgumentCaptor.forClass(TenantRegistrationRequest.class);
        verify(registrationService).registerTenant(reg.capture());
        assertThat(reg.getValue().getEmail()).isEqualTo("founder@newco.com");
        assertThat(reg.getValue().getTenantDomain()).isEqualTo("newco");
        assertThat(reg.getValue().isEmailPreVerified()).isTrue();
        assertThat(response.getHeader("Location"))
                .isEqualTo("https://auth.example.com/oauth/continue?tenantId=newco&redirectTo=%2Fstart");
    }

    @Test
    void completeSsoRegistration_startedInQueryParam_registersWithTheMarker() throws Exception {
        // setup
        when(registrationService.registerTenant(any())).thenReturn(tenant("newco", TenantStatus.ACTIVE));
        when(authAudit.signIn("google")).thenReturn(mock(SignIn.class, Answers.RETURNS_SELF));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).setValidator(new BindingOnlyValidator()).build();

        // execution
        mockMvc.perform(get("/oauth/login/sso/complete")
                        .param("tenantName", "NewCo")
                        .param("tenantDomain", "newco")
                        .param("startedIn", "desktop")
                        .param("heardFrom", "search")
                        .principal(session)
                        .sessionAttr(SsoRegistrationConstants.SESSION_ATTR_LOGIN_PENDING_STATE, "s")
                        .cookie(loginCookie()))
                .andExpect(status().isFound());

        // verifications
        assertThat(registeredRequest().getAttribution())
                .returns("desktop", Touchpoint::getStartedIn)
                .returns("search", Touchpoint::getHeardFrom);
    }

    @Test
    void completeSsoRegistration_sessionThatDidNotDeferTheLogin_registersNothing() throws Exception {
        MockHttpServletRequest request = bind(new MockHttpServletRequest("GET", "/oauth/login/sso/complete"));
        request.setCookies(loginCookie());

        controller.completeSsoRegistration("NewCo", "newco", null, session, request, response);

        verify(registrationService, never()).registerTenant(any());
        verify(authErrorResponder).send(eq(response), eq(request), eq("sso-login-complete"), any(AuthFlowException.class), eq(REGISTRATION_FAILED));
    }

    @Test
    void pendingSsoIdentity_sessionThatDidNotDeferTheLogin_conflict() {
        MockHttpServletRequest request = bind(new MockHttpServletRequest("GET", "/oauth/login/sso/pending"));
        request.setCookies(loginCookie());

        assertStatus(() -> controller.pendingSsoIdentity(null, session, request), HttpStatus.CONFLICT);
    }

    @Test
    void shouldNotRegisterAlreadyLinkedIdentityOnWeb() throws Exception {
        MockHttpServletRequest request = withLoginCookie();
        doThrow(new SsoAlreadyLinkedException()).when(ssoIdentityService).ensureNotAlreadyLinked(eq("google"), anyMap());

        controller.completeSsoRegistration("NewCo", "newco", null, session, request, response);

        verify(registrationService, never()).registerTenant(any());
        verify(authErrorResponder).send(eq(response), eq(request), eq("sso-login-complete"), any(SsoAlreadyLinkedException.class), eq(REGISTRATION_FAILED));
    }

    @Test
    void completeSsoRegistration_flowCookieExpired_recordsRefusalByTheProvidersEmail() throws Exception {
        Signup signup = signup();

        controller.completeSsoRegistration("NewCo", "newco", null, session, new MockHttpServletRequest(), response);

        verify(signup).setEmail("Founder@NewCo.com");
        assertThat(recordedRefusal(signup)).asInstanceOf(type(AuthFlowException.class))
                .returns(SSO_SESSION_EXPIRED, AuthFlowException::getCode)
                .returns("SSO session expired. Please sign in again.", AuthFlowException::getMessage);
    }

    @Test
    void shouldCompleteMobileSignupOnceAndBindTicket() {
        when(signupTicketService.peek("tk")).thenReturn(Optional.of(
                new PendingSignup("Founder@NewCo.com", "Fo", null, "google", true, "g-1", null, null, null)));
        when(ssoIdentityService.findBySubject("google", "g-1")).thenReturn(Optional.empty());
        Tenant registered = tenant("newco", TenantStatus.ACTIVE);
        registered.setOwnerId("owner-1");
        when(registrationService.registerTenant(any())).thenReturn(registered);

        var result = controller.completeSsoRegistrationByTicket(
                new SsoLoginController.SignupTicketCompleteRequest("tk", "NewCo", "NewCo", null));

        assertThat(result.tenantId()).isEqualTo("newco");
        verify(signupTicketService).bind("tk", "owner-1", "newco");
    }

    @Test
    void shouldReturnSameTenantForAlreadyBoundTicket() {
        when(signupTicketService.peek("tk")).thenReturn(Optional.of(
                new PendingSignup("f@newco.com", "F", "", "google", true, "g-1", "owner-1", "newco", null)));

        assertThat(controller.completeSsoRegistrationByTicket(
                new SsoLoginController.SignupTicketCompleteRequest("tk", "NewCo", "newco", null)).tenantId()).isEqualTo("newco");
        verify(registrationService, never()).registerTenant(any());
    }

    @Test
    void shouldRefuseMobileSignupOfLinkedSubject() {
        when(signupTicketService.peek("tk")).thenReturn(Optional.of(
                new PendingSignup("f@newco.com", "F", "", "google", true, "g-1", null, null, null)));
        when(ssoIdentityService.findBySubject("google", "g-1")).thenReturn(Optional.of(SsoIdentity.builder().build()));

        assertThatThrownBy(() -> controller.completeSsoRegistrationByTicket(
                new SsoLoginController.SignupTicketCompleteRequest("tk", "NewCo", "newco", null)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getReason()).isEqualTo("already_linked");
                });
        verify(registrationService, never()).registerTenant(any());
    }

    @Test
    void shouldMapRegistrationErrorsToHttpStatus() {
        when(signupTicketService.peek("tk")).thenReturn(Optional.of(
                new PendingSignup("f@newco.com", "F", "", "google", true, null, null, null, null)));
        when(registrationService.registerTenant(any()))
                .thenThrow(new IllegalArgumentException("This domain is already in use. Please try a different one."))
                .thenThrow(new IllegalStateException("gatekeeping"));

        assertStatus(() -> controller.completeSsoRegistrationByTicket(
                new SsoLoginController.SignupTicketCompleteRequest("tk", "NewCo", "taken", null)), HttpStatus.BAD_REQUEST);
        assertStatus(() -> controller.completeSsoRegistrationByTicket(
                new SsoLoginController.SignupTicketCompleteRequest("tk", "NewCo", "taken", null)), HttpStatus.CONFLICT);
    }

    @Test
    void completeSsoRegistrationByTicket_ticketExpired_answersConflict() {
        when(signupTicketService.peek("tk")).thenReturn(Optional.empty());

        assertStatus(() -> controller.completeSsoRegistrationByTicket(
                new SsoLoginController.SignupTicketCompleteRequest("tk", "NewCo", "newco", null)), HttpStatus.CONFLICT);
    }

    @Test
    void completeSsoRegistrationByTicket_ticketWithoutSubject_skipsLinkCheck() {
        ticketPeeks(new PendingSignup("Founder@NewCo.com", "Fo", "Under", "google", true, null, null, null, null));
        registrationSucceeds();

        controller.completeSsoRegistrationByTicket(new SsoLoginController.SignupTicketCompleteRequest("tk", "New Co", "NewCo", null));

        verifyNoInteractions(ssoIdentityService);
    }

    @Test
    void completeSsoRegistrationByTicket_newIdentity_registersTicketIdentityWithRequestedTenant() {
        ticketPeeks(new PendingSignup("Founder@NewCo.com", "Fo", "Under", "google", true, null, null, null, null));
        registrationSucceeds();

        controller.completeSsoRegistrationByTicket(new SsoLoginController.SignupTicketCompleteRequest("tk", "New Co", "NewCo", null));

        assertThat(registeredRequest())
                .returns("founder@newco.com", TenantRegistrationRequest::getEmail)
                .returns("Fo", TenantRegistrationRequest::getFirstName)
                .returns("Under", TenantRegistrationRequest::getLastName)
                .returns("New Co", TenantRegistrationRequest::getTenantName)
                .returns("newco", TenantRegistrationRequest::getTenantDomain)
                .returns(true, TenantRegistrationRequest::isEmailPreVerified);
    }

    @Test
    void completeSsoRegistrationByTicket_ticketWithoutNames_registersBlankNames() {
        ticketPeeks(new PendingSignup("Founder@NewCo.com", null, null, "apple", true, null, null, null, null));
        registrationSucceeds();

        controller.completeSsoRegistrationByTicket(new SsoLoginController.SignupTicketCompleteRequest("tk", "New Co", "NewCo", null));

        assertThat(registeredRequest())
                .returns("", TenantRegistrationRequest::getFirstName)
                .returns("", TenantRegistrationRequest::getLastName);
    }

    @Test
    void completeSsoRegistrationByTicket_appAndTicketCarrySource_registersTheAppsOwnFieldsAndTheTicketsCookieApart() {
        Touchpoint ticketCookie = Touchpoint.builder()
                .downloadId("download-from-cookie")
                .lastVisit(Visit.builder().utmSource("google").gclid("gclid-1").build())
                .build();
        Touchpoint appFields = Touchpoint.builder()
                .downloadId("download-from-app")
                .heardFrom("search")
                .build();
        ticketPeeks(new PendingSignup("Founder@NewCo.com", "Fo", "Under", "google", true, null, null, null, ticketCookie));
        registrationSucceeds();

        controller.completeSsoRegistrationByTicket(new SsoLoginController.SignupTicketCompleteRequest("tk", "New Co", "NewCo",
                appFields));

        assertThat(registeredRequest())
                .returns(appFields, TenantRegistrationRequest::getAttribution)
                .returns(ticketCookie, TenantRegistrationRequest::getDownloadCookie);
    }

    @Test
    void completeSsoRegistrationByTicket_ticketExpired_recordsTheExpiredTicketAsRefusal() {
        Signup signup = signup();
        when(signupTicketService.peek("tk")).thenReturn(Optional.empty());

        assertThatThrownBy(this::completeByTicket).asInstanceOf(type(ResponseStatusException.class))
                .returns("Signup session expired. Please sign in again.", ResponseStatusException::getReason);

        assertThat(recordedRefusal(signup)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Signup session expired. Please sign in again.");
    }

    @Test
    void completeSsoRegistrationByTicket_identityAlreadyLinked_recordsRefusalByTheTicketsEmail() {
        Signup signup = signup();
        ticketPeeks(new PendingSignup("f@newco.com", "F", "", "google", true, "g-1", null, null, null));
        when(ssoIdentityService.findBySubject("google", "g-1")).thenReturn(Optional.of(SsoIdentity.builder().build()));

        assertThatThrownBy(this::completeByTicket).asInstanceOf(type(ResponseStatusException.class))
                .returns("already_linked", ResponseStatusException::getReason);

        verify(signup).setEmail("f@newco.com");
        assertThat(recordedRefusal(signup)).asInstanceOf(type(ResponseStatusException.class))
                .returns(HttpStatus.CONFLICT, ResponseStatusException::getStatusCode)
                .returns("already_linked", ResponseStatusException::getReason);
    }

    @Test
    void completeSsoRegistrationByTicket_registrationRefused_recordsTheRegistrationsOwnRefusal() {
        Signup signup = signup();
        ticketPeeks(new PendingSignup("f@newco.com", "F", "", "google", true, null, null, null, null));
        IllegalArgumentException domainTaken = new IllegalArgumentException("This domain is already in use. Please try a different one.");
        when(registrationService.registerTenant(any(TenantRegistrationRequest.class))).thenThrow(domainTaken);

        assertThatThrownBy(this::completeByTicket).asInstanceOf(type(ResponseStatusException.class))
                .returns("This domain is already in use. Please try a different one.", ResponseStatusException::getReason);

        verify(signup).refused(domainTaken);
    }

    @Test
    void completeSsoRegistrationByTicket_ticketExpiresAfterRegistration_marksTheSignupRegisteredBeforeTheRefusal() {
        Signup signup = signup();
        ticketPeeks(new PendingSignup("f@newco.com", "F", "", "google", true, null, null, null, null));
        registrationSucceeds();
        IllegalStateException expired = new IllegalStateException("Signup session expired. Please sign in again.");
        doThrow(expired).when(signupTicketService).bind("tk", "owner-1", "tenant-1");

        assertThatThrownBy(this::completeByTicket).asInstanceOf(type(ResponseStatusException.class))
                .returns("Signup session expired. Please sign in again.", ResponseStatusException::getReason);

        InOrder inOrder = inOrder(signup);
        inOrder.verify(signup).setRegistered(true);
        inOrder.verify(signup).refused(expired);
    }

    private Signup signup() {
        Signup signup = mock(Signup.class);
        when(authAudit.signup("NewCo", "newco")).thenReturn(signup);
        return signup;
    }

    private void completeByTicket() {
        controller.completeSsoRegistrationByTicket(
                new SsoLoginController.SignupTicketCompleteRequest("tk", "NewCo", "newco", null));
    }

    private static Exception recordedRefusal(Signup signup) {
        ArgumentCaptor<Exception> refusal = ArgumentCaptor.forClass(Exception.class);
        verify(signup).refused(refusal.capture());
        return refusal.getValue();
    }

    private void ticketPeeks(PendingSignup pendingSignup) {
        when(signupTicketService.peek("tk")).thenReturn(Optional.of(pendingSignup));
    }

    private void registrationSucceeds() {
        Tenant registered = tenant("tenant-1", TenantStatus.ACTIVE);
        registered.setOwnerId("owner-1");
        when(registrationService.registerTenant(any(TenantRegistrationRequest.class))).thenReturn(registered);
    }

    private TenantRegistrationRequest registeredRequest() {
        ArgumentCaptor<TenantRegistrationRequest> captor = ArgumentCaptor.forClass(TenantRegistrationRequest.class);
        verify(registrationService).registerTenant(captor.capture());
        return captor.getValue();
    }
}
