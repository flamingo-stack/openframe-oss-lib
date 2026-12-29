package com.openframe.security.oauth.service.person;

import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.text.ParseException;
import java.util.Collection;
import java.util.Map;

import static com.openframe.security.oauth.exception.person.PersonAuthRefusal.DEVICE_TOKEN_REQUIRED;
import static org.springframework.util.StringUtils.hasText;

@Component
@ConditionalOnPersonAuth
public class DeviceTokenClaimsRule {

    private static final String ISSUER_CLAIM = "iss";
    private static final String ROLES_CLAIM = "roles";
    private static final String MACHINE_ID_CLAIM = "machine_id";
    private static final String USER_ID_CLAIM = "userId";
    private static final String TOKEN_USE_CLAIM = "token_use";
    private static final String AGENT_ROLE = "AGENT";
    private static final String TENANT_SEPARATOR = "/";

    private final String deviceTokenIssuer;

    public DeviceTokenClaimsRule(@Value("${jwt.issuer:https://auth.openframe.com}") String deviceTokenIssuer) {
        this.deviceTokenIssuer = deviceTokenIssuer;
    }

    public String machineIdOf(String deviceToken, String tenantId) {
        Map<String, Object> claims = readClaims(deviceToken);
        if (!isDeviceTokenOf(claims, tenantId)) {
            throw PersonAuthRefusedException.of(DEVICE_TOKEN_REQUIRED);
        }
        Object machineId = claims.get(MACHINE_ID_CLAIM);
        return machineId.toString();
    }

    private Map<String, Object> readClaims(String token) {
        try {
            JWT jwt = JWTParser.parse(token);
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            return claims.getClaims();
        } catch (ParseException | RuntimeException unreadable) {
            throw PersonAuthRefusedException.of(DEVICE_TOKEN_REQUIRED, unreadable);
        }
    }

    private boolean isDeviceTokenOf(Map<String, Object> claims, String tenantId) {
        return hasDeviceIssuer(claims, tenantId)
                && hasAgentRole(claims)
                && hasMachineId(claims)
                && isNeitherStaffNorTyped(claims);
    }

    private boolean hasDeviceIssuer(Map<String, Object> claims, String tenantId) {
        Object issuer = claims.get(ISSUER_CLAIM);
        String issuerOfTenant = deviceTokenIssuer + TENANT_SEPARATOR + tenantId;
        return deviceTokenIssuer.equals(issuer) || issuerOfTenant.equals(issuer);
    }

    private static boolean hasAgentRole(Map<String, Object> claims) {
        return claims.get(ROLES_CLAIM) instanceof Collection<?> roles && roles.contains(AGENT_ROLE);
    }

    private static boolean hasMachineId(Map<String, Object> claims) {
        return claims.get(MACHINE_ID_CLAIM) instanceof String machineId && hasText(machineId);
    }

    private static boolean isNeitherStaffNorTyped(Map<String, Object> claims) {
        return !claims.containsKey(USER_ID_CLAIM) && !claims.containsKey(TOKEN_USE_CLAIM);
    }
}
