package com.openframe.api.controller;

import org.springframework.security.core.context.SecurityContextHolder;
import com.openframe.api.security.ApiKeyAccess;
import com.openframe.api.dto.ApiKeyResponse;
import com.openframe.api.dto.CreateApiKeyRequest;
import com.openframe.api.dto.CreateApiKeyResponse;
import com.openframe.api.dto.UpdateApiKeyRequest;
import com.openframe.api.service.ApiKeyService;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static com.openframe.data.document.audit.AuditAction.API_KEY_CREATE;
import static com.openframe.data.document.audit.AuditAction.API_KEY_DELETE;
import static com.openframe.data.document.audit.AuditAction.API_KEY_ROTATE;
import static com.openframe.data.document.audit.AuditAction.API_KEY_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.API_KEY_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.DESCRIPTION;
import static com.openframe.data.document.audit.AuditDetailKey.ENABLED;
import static com.openframe.data.document.audit.AuditDetailKey.EXPIRES_AT;
import static com.openframe.data.document.audit.AuditDetailKey.NAME;
import static com.openframe.data.document.audit.AuditDetailKey.ROLE_ID;

/**
 * API keys: the list is the caller's own; one key is read, edited, deleted or rotated by its owner (View) or by
 * anyone with API keys Manage, which covers every key of the tenant.
 */
@RequiresPermission(Permissions.API_KEYS_VIEW)
@Slf4j
@RestController
@RequestMapping("/api-keys")
@RequiredArgsConstructor
public class ApiKeyController {

    private final ApiKeyService apiKeyService;
    private final ApiKeyAccess apiKeyAccess;

    @GetMapping
    public List<ApiKeyResponse> getApiKeys(@AuthenticationPrincipal AuthPrincipal principal) {
        log.debug("Fetching API keys for user: {}", principal.getId());
        return apiKeyService.getApiKeysForUser(principal.getId());
    }

    /**
     * A key with its own role passes the grant rules: never Owner, nothing above the caller's own role and
     * customers. A key without one follows its owner and is never wider.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@grantRules.canGrantKey(#request.roleId(), #request.customers(), authentication)")
    @Audited(action = API_KEY_CREATE, targetId = "#result.apiKey.id", targetName = "#request.name()",
            details = {
                    @AuditDetail(key = EXPIRES_AT, value = "#request.expiresAt()"),
                    @AuditDetail(key = ROLE_ID, value = "#request.roleId()")})
    public CreateApiKeyResponse createApiKey(
            @Valid @RequestBody CreateApiKeyRequest request,
            @AuthenticationPrincipal AuthPrincipal principal) {
        log.debug("Creating API key '{}' for user: {}", request.name(), principal.getId());
        return apiKeyService.createApiKey(principal.getId(), request);
    }

    @GetMapping("/{keyId}")
    @PreAuthorize("@apiKeyAccess.canUse(#keyId, authentication)")
    public ApiKeyResponse getApiKey(
            @PathVariable String keyId,
            @AuthenticationPrincipal AuthPrincipal principal) {
        log.debug("Fetching API key {} for user: {}", keyId, principal.getId());
        return apiKeyService.getApiKeyById(keyId, principal.getId(), everyKey());
    }

    @PutMapping("/{keyId}")
    @Audited(action = API_KEY_UPDATE, targetId = "#keyId",
            details = {
                    @AuditDetail(key = NAME, value = "#request.name()", onlyWhenNoResult = true),
                    @AuditDetail(key = DESCRIPTION, value = "#request.description()", onlyWhenNoResult = true),
                    @AuditDetail(key = ENABLED, value = "#request.enabled()", onlyWhenNoResult = true),
                    @AuditDetail(key = EXPIRES_AT, value = "#request.expiresAt()", onlyWhenNoResult = true)})
    @PreAuthorize("@apiKeyAccess.canUse(#keyId, authentication)")
    public ApiKeyResponse updateApiKey(
            @PathVariable String keyId,
            @Valid @RequestBody UpdateApiKeyRequest request,
            @AuthenticationPrincipal AuthPrincipal principal) {
        log.debug("Updating API key {} for user: {}", keyId, principal.getId());
        return apiKeyService.updateApiKey(keyId, principal.getId(), request,
                everyKey());
    }

    @DeleteMapping("/{keyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Audited(action = API_KEY_DELETE, targetId = "#keyId")
    @PreAuthorize("@apiKeyAccess.canUse(#keyId, authentication)")
    public void deleteApiKey(
            @PathVariable String keyId,
            @AuthenticationPrincipal AuthPrincipal principal) {
        log.debug("Deleting API key {} for user: {}", keyId, principal.getId());
        apiKeyService.deleteApiKey(keyId, principal.getId(), everyKey());
    }

    @PostMapping("/{keyId}/regenerate")
    @Audited(action = API_KEY_ROTATE, targetId = "#keyId",
            details = {
                    @AuditDetail(key = API_KEY_IDS, value = "{#result.apiKey.id}"),
                    @AuditDetail(key = ENABLED, value = "#result.apiKey.enabled")})
    @PreAuthorize("@apiKeyAccess.canUse(#keyId, authentication)")
    public CreateApiKeyResponse regenerateApiKey(
            @PathVariable String keyId,
            @AuthenticationPrincipal AuthPrincipal principal) {
        log.debug("Regenerating API key {} for user: {}", keyId, principal.getId());
        return apiKeyService.regenerateApiKey(keyId, principal.getId(),
                everyKey());
    }

    /** Whether the caller works on every key of the tenant (API keys Manage), not only their own. */
    private boolean everyKey() {
        return apiKeyAccess.managesEveryKey(SecurityContextHolder.getContext().getAuthentication());
    }
}
