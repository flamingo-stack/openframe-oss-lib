package com.openframe.external.security;

import com.openframe.access.AccessLookupException;
import com.openframe.access.AccessResolver;
import com.openframe.access.AccessRefusedException;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessUnavailableException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Objects;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY_ID;
import static com.openframe.core.constants.HttpHeaders.X_USER_ID;
import static org.springframework.util.StringUtils.hasText;

/**
 * Builds the request's {@link AccessAuthentication} from the API key the gateway validated
 * ({@code X-API-Key-Id}), read again from the store with its owner's current access. {@code shadow} only logs what
 * {@code enforce} would answer; {@code enforce} answers 401 for a refused key and 503 when the store is down.
 */
@Slf4j
class ApiKeyAccessFilter extends OncePerRequestFilter {

    private final AccessMode mode;
    private final AccessResolver resolver;
    private final TenantIdProvider tenantIdProvider;
    private final AuthenticationEntryPoint entryPoint;
    private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

    ApiKeyAccessFilter(AccessMode mode, AccessResolver resolver, TenantIdProvider tenantIdProvider,
                       AuthenticationEntryPoint entryPoint) {
        if (mode == AccessMode.OFF) {
            throw new IllegalArgumentException("The API key access filter runs in shadow or enforce mode only");
        }
        this.mode = mode;
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.tenantIdProvider = tenantIdProvider;
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String keyId = request.getHeader(X_API_KEY_ID);
        if (!hasText(keyId)) {
            logMissingKey(request);
            chain.doFilter(request, response);
            return;
        }
        String tenantId = tenantIdProvider.getTenantId();
        String claimedOwner = request.getHeader(X_USER_ID);
        try {
            AccessAuthentication authentication = authenticate(tenantId, keyId, claimedOwner);
            if (mode == AccessMode.ENFORCE) {
                setAuthentication(authentication);
            }
        } catch (AuthenticationException refused) {
            if (mode == AccessMode.ENFORCE) {
                contexts.clearContext();
                entryPoint.commence(request, response, refused);
                return;
            }
            logShadowRefusal(refused, keyId, tenantId);
        } catch (RuntimeException failure) {
            if (mode == AccessMode.ENFORCE) {
                throw failure;
            }
            log.error("Access shadow: resolution failed for API key {} tenant {}", keyId, tenantId, failure);
        }
        chain.doFilter(request, response);
    }

    /**
     * The key's access and its stored owner. A request naming another owner than the store did not come from the
     * gateway as it is today, which always sets both headers from the same key.
     */
    private AccessAuthentication authenticate(String tenantId, String keyId, String claimedOwner) {
        AccessResolver.ApiKeyAccess key = resolve(tenantId, keyId);
        if (isOtherOwner(claimedOwner, key.getOwnerId())) {
            throw new AccessRefusedException("API key " + keyId + " does not belong to the user the request names");
        }
        return AccessAuthentication.forApiKey(key.getOwnerId(), tenantId, key.getAccess());
    }

    private AccessResolver.ApiKeyAccess resolve(String tenantId, String keyId) {
        try {
            return resolver.resolveApiKeyWithOwner(tenantId, keyId);
        } catch (AccessLookupException failure) {
            throw new AccessUnavailableException("Access lookup failed", failure);
        }
    }

    /** One line per shadow refusal: a store failure with its cause, anything else as what enforce would answer. */
    private static void logShadowRefusal(AuthenticationException refused, String keyId, String tenantId) {
        if (refused instanceof AccessUnavailableException) {
            log.error("Access shadow: resolution failed for API key {} tenant {}", keyId, tenantId,
                    refused.getCause());
            return;
        }
        log.warn("Access shadow: would answer {} for API key {} tenant {}: {}",
                refused.getClass().getSimpleName(), keyId, tenantId, refused.getMessage());
    }

    private static boolean isOtherOwner(String claimedOwner, String storedOwner) {
        return hasText(claimedOwner) && !claimedOwner.equals(storedOwner);
    }

    private void setAuthentication(AccessAuthentication authentication) {
        SecurityContext context = contexts.createEmptyContext();
        context.setAuthentication(authentication);
        contexts.setContext(context);
    }

    private boolean isShadowOfKeyOnlyPath(HttpServletRequest request) {
        return mode == AccessMode.SHADOW && ExternalApiPaths.KEY_ONLY.matches(request);
    }

    /** In shadow, a key-only path called without a key is what enforce would refuse. */
    private void logMissingKey(HttpServletRequest request) {
        if (isShadowOfKeyOnlyPath(request)) {
            log.warn("Access shadow: would answer 401 for {} {}: no API key", request.getMethod(),
                    request.getRequestURI());
        }
    }
}
