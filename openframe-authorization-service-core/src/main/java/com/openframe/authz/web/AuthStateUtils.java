package com.openframe.authz.web;


import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.openframe.core.constants.SsoFlowCookieNames;

import static com.openframe.authz.security.SsoRegistrationConstants.SESSION_ATTR_LOGIN_PENDING_STATE;

public final class AuthStateUtils {
    private AuthStateUtils() {
    }

    public static final String JSESSIONID = "JSESSIONID";

    /**
     * Drops any SSO flow cookie other than the one about to be issued. Without this an abandoned flow
     * leaves its cookie alive for the full TTL, and the callback then has two flows to choose between.
     */
    public static void clearOtherSsoFlowCookies(HttpServletResponse response, String keepCookieName) {
        for (String name : SsoFlowCookieNames.ALL) {
            if (!name.equals(keepCookieName)) {
                clearCookie(response, name);
            }
        }
    }

    /**
     * Drops every SSO flow cookie. Used on flow failure: a cookie that outlives its failed flow
     * keeps injecting its state into subsequent logins and steals their callbacks.
     */
    public static void clearSsoFlowCookies(HttpServletResponse response) {
        for (String name : SsoFlowCookieNames.ALL) {
            clearCookie(response, name);
        }
    }

    public static void clearAuthState(HttpServletRequest request, HttpServletResponse response) {
        var existing = request.getSession(false);
        if (existing != null) {
            try {
                existing.invalidate();
            } catch (Exception ignored) {
            }
        }
        clearCookie(response, JSESSIONID, "/");
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isBlank()) {
            clearCookie(response, JSESSIONID, ctx);
        }
    }

    /**
     * Tells whether this session is the one an email-less SSO login deferred to the consent page or
     * to registration with the given flow state. The stamp is written only after the email trust
     * gate, so a session without it has not been allowed to finalize.
     */
    public static boolean isPendingLoginSession(HttpServletRequest request, String state) {
        var session = request.getSession(false);
        return session != null && state != null
                && state.equals(session.getAttribute(SESSION_ATTR_LOGIN_PENDING_STATE));
    }

    /** Ends the deferral once it is finalized, so the stamp cannot finalize twice. */
    public static void clearPendingLoginSession(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(SESSION_ATTR_LOGIN_PENDING_STATE);
        }
    }

    public static void clearCookie(HttpServletResponse response, String name, String path) {
        Cookie c = new Cookie(name, "");
        c.setHttpOnly(true);
        c.setSecure(true);
        c.setPath(path);
        c.setMaxAge(0);
        response.addCookie(c);
    }

    public static void clearCookie(HttpServletResponse response, String name) {
        clearCookie(response, name, "/");
    }
}
