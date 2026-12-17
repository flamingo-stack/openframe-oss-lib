package com.openframe.api.controller;

import com.openframe.api.service.tenant.SuperUserResolver;
import com.openframe.security.access.AccessExempt;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@AccessExempt(reason = "own profile")
@Slf4j
@RestController
@RequiredArgsConstructor
public class MeController {

    private final SuperUserResolver superUserResolver;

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

        return ResponseEntity.ok(Map.of(
                "authenticated", true,
                "user", Map.of(
                        "id", principal.getId(),
                        "email", principal.getEmail(),
                        "displayName", principal.getDisplayName(),
                        "roles", principal.getRoles(),
                        "tenantId", principal.getTenantId(),
                        "isSuperUser", superUserResolver.isSuperUser(principal)
                )
        ));
    }
}
