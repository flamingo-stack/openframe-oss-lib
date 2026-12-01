package com.openframe.authz.config.tenant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static com.openframe.authz.security.SsoRegistrationConstants.ONBOARDING_TENANT_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantFiltersTest {

    private final TenantContextFilter tenantFilter = new TenantContextFilter();
    private final TenantForwardedPrefixFilter prefixFilter = new TenantForwardedPrefixFilter();

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    /** Runs the tenant filter and reports the tenant the downstream chain saw. */
    private String tenantSeenBy(MockHttpServletRequest request) throws ServletException, IOException {
        AtomicReference<String> seen = new AtomicReference<>();
        FilterChain chain = (req, res) -> seen.set(TenantContext.getTenantId());
        tenantFilter.doFilter(request, new MockHttpServletResponse(), chain);
        return seen.get();
    }

    /** Runs the tenant filter with a chain that creates the session, as Spring Security or a controller does. */
    private HttpSession sessionCreatedDownstream(MockHttpServletRequest request) throws ServletException, IOException {
        AtomicReference<HttpSession> created = new AtomicReference<>();
        FilterChain chain = (req, res) -> created.set(((HttpServletRequest) req).getSession(true));
        tenantFilter.doFilter(request, new MockHttpServletResponse(), chain);
        return created.get();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/acme/oauth2/authorize", "/acme/.well-known/openid-configuration", "/acme/connect/register",
            "/acme/login", "/acme/userinfo"})
    void shouldTakeTenantFromPathOfSasEndpoints(String path) throws Exception {
        assertThat(tenantSeenBy(new MockHttpServletRequest("GET", path))).isEqualTo("acme");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/login/oauth2/x", "/sso/oauth2/x", "/sas/oauth2/x", "/public/oauth2/x", "/.well-known/oauth2/x",
            "/acme/other", "/acme"})
    void shouldNotTreatReservedOrNonSasPathsAsTenant(String path) throws Exception {
        assertThat(tenantSeenBy(new MockHttpServletRequest("GET", path))).isNull();
    }

    @Test
    void shouldStripContextPathBeforeReadingTenant() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sas/acme/oauth2/token");
        request.setContextPath("/sas");

        assertThat(tenantSeenBy(request)).isEqualTo("acme");
    }

    @Test
    void shouldFallBackToQueryParameterThenSession() throws Exception {
        MockHttpServletRequest byParam = new MockHttpServletRequest("GET", "/oauth2/authorization/google");
        byParam.setParameter("tenant", "acme");
        MockHttpServletRequest bySession = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(TenantContextFilter.TENANT_ID, "stored");
        bySession.setSession(session);

        assertThat(tenantSeenBy(byParam)).isEqualTo("acme");
        assertThat(tenantSeenBy(bySession)).isEqualTo("stored");
    }

    @Test
    void shouldInvalidateSessionWhenSwitchingBetweenRealTenants() throws Exception {
        MockHttpSession tenantASession = new MockHttpSession();
        tenantASession.setAttribute(TenantContextFilter.TENANT_ID, "tenant-a");
        tenantASession.setAttribute("SPRING_SECURITY_CONTEXT", "authenticated-in-a");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/tenant-b/oauth2/authorize");
        request.setSession(tenantASession);

        HttpSession created = sessionCreatedDownstream(request);

        assertThat(tenantASession.isInvalid()).isTrue();
        assertThat(created).isNotSameAs(tenantASession);
        assertThat(created.getAttribute(TenantContextFilter.TENANT_ID)).isEqualTo("tenant-b");
        assertThat(created.getAttribute("SPRING_SECURITY_CONTEXT")).isNull();
    }

    @Test
    void shouldKeepSessionWhenMovingFromOnboardingToRealTenant() throws Exception {
        MockHttpSession onboarding = new MockHttpSession();
        onboarding.setAttribute(TenantContextFilter.TENANT_ID, ONBOARDING_TENANT_ID);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/new-tenant/oauth2/authorize");
        request.setSession(onboarding);

        assertThat(tenantSeenBy(request)).isEqualTo("new-tenant");
        assertThat(onboarding.isInvalid()).isFalse();
        assertThat(onboarding.getAttribute(TenantContextFilter.TENANT_ID)).isEqualTo("new-tenant");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/made-up/oauth2/jwks", "/made-up/.well-known/openid-configuration", "/made-up/oauth2/token"})
    void shouldNotCreateSessionWhenNothingDownstreamNeedsOne(String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);

        assertThat(tenantSeenBy(request)).isEqualTo("made-up");
        assertThat(request.getSession(false)).isNull();
    }

    @Test
    void shouldNotCreateSessionForQueryTenantOnRootDiscovery() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/.well-known/openid-configuration");
        request.setParameter("tenant", "made-up");

        assertThat(tenantSeenBy(request)).isEqualTo("made-up");
        assertThat(request.getSession(false)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/acme/oauth2/authorize", "/acme/login", "/oauth2/authorization/google?tenant=acme"})
    void shouldWriteTenantIntoSessionCreatedDownstream(String path) throws Exception {
        String[] parts = path.split("\\?tenant=");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", parts[0]);
        if (parts.length > 1) {
            request.setParameter("tenant", parts[1]);
        }

        HttpSession created = sessionCreatedDownstream(request);

        assertThat(created.getAttribute(TenantContextFilter.TENANT_ID)).isEqualTo("acme");
    }

    @Test
    void shouldKeepTenantInExistingSessionWithoutDownstreamAccess() throws Exception {
        MockHttpSession existing = new MockHttpSession();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/acme/oauth2/authorize");
        request.setSession(existing);

        assertThat(tenantSeenBy(request)).isEqualTo("acme");
        assertThat(existing.getAttribute(TenantContextFilter.TENANT_ID)).isEqualTo("acme");
    }

    @Test
    void shouldKeepTenantPinnedDownstreamOnLaterSessionAccess() throws Exception {
        MockHttpSession previous = new MockHttpSession();
        previous.setAttribute(TenantContextFilter.TENANT_ID, "previous-tenant");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth/register");
        request.setSession(previous);
        AtomicReference<HttpSession> pinned = new AtomicReference<>();
        FilterChain registrationLogin = (req, res) -> {
            HttpServletRequest http = (HttpServletRequest) req;
            http.getSession(false).invalidate();
            HttpSession fresh = http.getSession(true);
            fresh.setAttribute(TenantContextFilter.TENANT_ID, "new-owner-tenant");
            pinned.set(http.getSession(false));
        };

        tenantFilter.doFilter(request, new MockHttpServletResponse(), registrationLogin);

        assertThat(pinned.get().getAttribute(TenantContextFilter.TENANT_ID)).isEqualTo("new-owner-tenant");
    }

    @Test
    void shouldClearTenantContextEvenWhenChainThrows() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/acme/oauth2/token");

        assertThatThrownBy(() -> tenantFilter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.getTenantId()).isNull();
    }

    private String prefixSeenBy(MockHttpServletRequest request) throws ServletException, IOException {
        AtomicReference<String> seen = new AtomicReference<>();
        prefixFilter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(((HttpServletRequest) req).getHeader("X-Forwarded-Prefix")));
        return seen.get();
    }

    @ParameterizedTest
    @CsvSource({"/oauth2/token,/acme", "/.well-known/openid-configuration,/acme", "/connect/register,/acme", "/userinfo,/acme"})
    void shouldAddTenantPrefixToUnprefixedSasEndpoints(String path, String expected) throws Exception {
        TenantContext.setTenantId("acme");

        assertThat(prefixSeenBy(new MockHttpServletRequest("GET", path))).isEqualTo(expected);
    }

    @Test
    void shouldLeaveOtherRequestsAlone() throws Exception {
        TenantContext.setTenantId("acme");
        MockHttpServletRequest alreadyPrefixed = new MockHttpServletRequest("GET", "/acme/oauth2/token");
        MockHttpServletRequest withHeader = new MockHttpServletRequest("GET", "/oauth2/token");
        withHeader.addHeader("X-Forwarded-Prefix", "/sas");

        assertThat(prefixSeenBy(alreadyPrefixed)).isNull();
        assertThat(prefixSeenBy(withHeader)).isEqualTo("/sas");
        assertThat(prefixSeenBy(new MockHttpServletRequest("GET", "/login"))).isNull();
        TenantContext.clear();
        assertThat(prefixSeenBy(new MockHttpServletRequest("GET", "/oauth2/token"))).isNull();
    }
}
