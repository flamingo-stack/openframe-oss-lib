package com.openframe.authz.config.tenant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

import static com.openframe.authz.security.SsoRegistrationConstants.ONBOARDING_TENANT_ID;

@Slf4j
@Component
@Order(TenantContextFilter.ORDER)
public class TenantContextFilter extends OncePerRequestFilter {

    /**
     * Right after Spring Session's filter. This filter reads and writes TENANT_ID in the HTTP session,
     * so it has to see the Redis-backed session: ahead of Spring Session it would get Tomcat's own
     * in-memory session, which sets a second JSESSIONID cookie that the Redis one then overwrites,
     * and TENANT_ID is gone on the next request.
     */
    public static final int ORDER = SessionRepositoryFilter.DEFAULT_ORDER + 10;

    public static final String TENANT_ID = "TENANT_ID";

    private static final Set<String> EXCLUDED_CONTEXTS = Set.of("login", "sso", "sas", "public", ".well-known");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        HttpServletRequest chainRequest = request;
        try {
            String tenantId = null;
            String appPath = getString(request);

            if (appPath.length() > 1) {
                String[] parts = appPath.split("/", 3); // ["", maybeTenant, rest]
                if (parts.length >= 3) {
                    String maybeTenant = parts[1];
                    String rest = "/" + parts[2];
                    if (!maybeTenant.isBlank() && !EXCLUDED_CONTEXTS.contains(maybeTenant)
                            && (rest.startsWith("/oauth2/")
                            || rest.startsWith("/.well-known/")
                            || rest.startsWith("/connect/")
                            || rest.equals("/login")
                            || rest.equals("/userinfo"))) {
                        tenantId = maybeTenant;
                    }
                }
            }
            if (tenantId == null || tenantId.equals(".well-known")) {
                String qp = request.getParameter("tenant");
                if (qp != null && !qp.isBlank()) tenantId = qp;
            }
            if (tenantId == null || tenantId.equals(".well-known")) {
                Object sess = request.getSession(false) != null ? request.getSession(false).getAttribute(TENANT_ID) : null;
                if (sess instanceof String s && !s.isBlank()) {
                    tenantId = s;
                }
            }

            if (tenantId != null && !tenantId.equals(".well-known")) {
                var session = request.getSession(false);
                if (session != null) {
                    Object oldTenantId = session.getAttribute(TENANT_ID);
                    if (oldTenantId != null && !tenantId.equals(oldTenantId)) {
                        // Allow switching from onboarding pseudo-tenant to the real tenant without losing the auth context.
                        // This is used after successful SSO onboarding flows where we finalize tenant creation under
                        // tenant=sso-onboarding, then continue into /sas/{realTenantId}/oauth2/authorize.
                        if (ONBOARDING_TENANT_ID.equals(oldTenantId)) {
                            log.debug("Tenant changed from onboarding '{}' to '{}' - preserving session", oldTenantId, tenantId);
                        } else {
                            log.debug("Tenant changed from {} to {} - invalidating old session", oldTenantId, tenantId);
                            session.invalidate();
                            session = null;
                        }
                    }
                }
                if (session != null) {
                    session.setAttribute(TENANT_ID, tenantId);
                }

                TenantContext.setTenantId(tenantId);
                chainRequest = new TenantSessionRequest(request, tenantId);
            }
            filterChain.doFilter(chainRequest, response);
        } finally {
            TenantContext.clear();
        }
    }

    /**
     * Writes the tenant into the session when something down the chain creates one (Spring Security saving
     * the authorization request or the CSRF token, a controller). This filter never creates a session itself:
     * public documents such as the JWK set and OpenID discovery answer without one, so a request naming any
     * tenant id, real or made up, does not write to the session store.
     */
    private static final class TenantSessionRequest extends HttpServletRequestWrapper {

        private final String tenantId;

        private TenantSessionRequest(HttpServletRequest request, String tenantId) {
            super(request);
            this.tenantId = tenantId;
        }

        /**
         * Stamps the tenant only on the session this call creates. A session that already exists keeps the
         * tenant it holds: code down the chain may pin a different one on purpose (RegistrationSessionLogin
         * pins the new owner's tenant), and later calls in the same request must not overwrite it.
         */
        @Override
        public HttpSession getSession(boolean create) {
            boolean existed = super.getSession(false) != null;
            HttpSession session = super.getSession(create);
            if (session != null && !existed) {
                session.setAttribute(TENANT_ID, tenantId);
            }
            return session;
        }

        @Override
        public HttpSession getSession() {
            return getSession(true);
        }
    }

    private static String getString(HttpServletRequest request) {
        String requestUri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String appPath;
        if (requestUri == null) {
            appPath = "/";
        } else if (contextPath != null && !contextPath.isEmpty() && requestUri.startsWith(contextPath)) {
            appPath = requestUri.substring(contextPath.length());
            if (appPath.isEmpty()) appPath = "/";
        } else {
            appPath = requestUri;
        }
        return appPath;
    }
}


