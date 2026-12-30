package com.openframe.external.security;

import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.constants.HttpHeaders;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static com.openframe.data.document.audit.AuditAction.API_KEY_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditDetailKey.PATH;
import static org.springframework.util.StringUtils.hasText;

/**
 * Turns the identity the gateway resolved from an API key ({@code X-User-Id}) into the
 * {@link AuthPrincipal} the domain services expect, so external calls run exactly as that user
 * would from the dashboard. The gateway has already validated the key and applied rate limits.
 */
@Component
@RequiredArgsConstructor
public class ApiKeyPrincipalResolver {

    private final UserRepository userRepository;
    private final TenantIdProvider tenantIdProvider;

    @Audited(action = API_KEY_AUTH_FAIL, storeIf = "false",
            details = @AuditDetail(key = PATH,
                    value = "T(com.openframe.external.security.ApiKeyPrincipalResolver).requestPath()"))
    public AuthPrincipal resolve(String userId) {
        if (!hasText(userId)) {
            throw new UnauthorizedException("API key is not bound to a user");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("API key owner not found"));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ForbiddenException("API key owner is not active");
        }
        return AuthPrincipal.builder()
                .id(user.getId())
                .email(user.getEmail())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .roles(UserRole.effective(user.getRoles()).stream().map(Enum::name).toList())
                .scopes(List.of())
                .tenantId(tenantIdProvider.getTenantId())
                .actorType(ActorType.ADMIN)
                .apiKeyId(requestApiKeyId())
                .build();
    }

    private static String requestApiKeyId() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getHeader(HttpHeaders.X_API_KEY_ID)
                : null;
    }

    public static String requestPath() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getMethod() + " " + attributes.getRequest().getRequestURI()
                : null;
    }
}
