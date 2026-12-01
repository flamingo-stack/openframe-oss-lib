package com.openframe.authz.config.tenant;

import com.openframe.authz.exception.UnknownTenantException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Turns an {@link UnknownTenantException} from anywhere down the chain into a 404. The JWK set endpoint
 * wraps whatever the key source throws in an IllegalStateException, which would otherwise surface as a 500,
 * so the cause chain is searched rather than the top-level exception.
 */
public class UnknownTenantFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } catch (RuntimeException | ServletException | IOException e) {
            if (!hasUnknownTenantCause(e) || response.isCommitted()) {
                throw e;
            }
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private static boolean hasUnknownTenantCause(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof UnknownTenantException) {
                return true;
            }
        }
        return false;
    }
}
