package com.openframe.api.controller;

import com.openframe.api.service.access.MeAccessService;
import com.openframe.api.service.tenant.SuperUserResolver;
import com.openframe.security.access.AccessExempt;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The signed-in caller. {@code authenticated} and {@code user} are unchanged for the frontend and the e2e tests
 * ({@code MeContractTest} guards them); {@code type}, {@code role}, {@code levels}, {@code customers},
 * {@code permissions} and {@code features} feed the permission gates (design doc #55, section 5).
 */
@AccessExempt(reason = "own profile")
@Slf4j
@RestController
@RequiredArgsConstructor
public class MeController {

    private final SuperUserResolver superUserResolver;
    private final MeAccessService meAccessService;

    @GetMapping("/me")
    public ResponseEntity<?> getCurrentUser(@AuthenticationPrincipal AuthPrincipal principal) {
        if (principal == null) {
            log.warn("No authenticated principal found");
            return ResponseEntity.status(401).body(Map.of(
                    "error", "unauthorized",
                    "error_description", "No authenticated user found"
            ));
        }

        log.debug("Getting current user info for: {}", principal.getId());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", true);
        body.put("user", Map.of(
                "id", principal.getId(),
                "email", principal.getEmail(),
                "displayName", principal.getDisplayName(),
                "roles", principal.getRoles(),
                "tenantId", principal.getTenantId(),
                "isSuperUser", superUserResolver.isSuperUser(principal)
        ));
        body.putAll(meAccessService.describe(SecurityContextHolder.getContext().getAuthentication(), principal));
        return ResponseEntity.ok(body);
    }
}
