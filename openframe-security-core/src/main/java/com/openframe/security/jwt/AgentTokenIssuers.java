package com.openframe.security.jwt;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class AgentTokenIssuers {

    private static final String SEPARATOR = "/";
    private static final int SEPARATOR_LENGTH = 1;
    private static final Pattern TENANT_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final JwtConfig jwtConfig;

    public String ofTenant(String tenantId) {
        if (!isTenantId(tenantId)) {
            throw new IllegalArgumentException("Not a tenant id: " + tenantId);
        }
        String sharedIssuer = jwtConfig.getIssuer();
        if (!StringUtils.hasText(sharedIssuer)) {
            throw new IllegalStateException("The agent token issuer is not configured");
        }
        return sharedIssuer + SEPARATOR + tenantId;
    }

    public boolean isOfTenant(String issuer) {
        String sharedIssuer = jwtConfig.getIssuer();
        if (isEitherMissing(issuer, sharedIssuer)) {
            return false;
        }
        String prefix = sharedIssuer + SEPARATOR;
        if (!issuer.startsWith(prefix)) {
            return false;
        }
        int tenantIdStart = prefix.length();
        String tenantId = issuer.substring(tenantIdStart);
        return isTenantId(tenantId);
    }

    public String tenantIdOf(String issuer) {
        if (!isOfTenant(issuer)) {
            throw new IllegalArgumentException("Not an agent token issuer of a tenant: " + issuer);
        }
        int tenantIdStart = issuer.lastIndexOf(SEPARATOR) + SEPARATOR_LENGTH;
        return issuer.substring(tenantIdStart);
    }

    private static boolean isEitherMissing(String issuer, String sharedIssuer) {
        return issuer == null || !StringUtils.hasText(sharedIssuer);
    }

    private static boolean isTenantId(String candidate) {
        return candidate != null && TENANT_ID.matcher(candidate).matches();
    }
}
