package com.openframe.api.controller;

import com.openframe.api.dto.SSOConfigRequest;
import com.openframe.api.dto.SSOConfigResponse;
import com.openframe.api.dto.SSOConfigStatusResponse;
import com.openframe.api.dto.SSODomainVerificationResponse;
import com.openframe.api.dto.SSODomainVerifyRequest;
import com.openframe.api.dto.SSOProviderInfo;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.SSOConfigService;
import com.openframe.api.service.SSODomainVerificationService;
import com.openframe.audit.Audited;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static com.openframe.api.service.SSOConfigService.isOpenframeLogin;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_SECRET_VIEW;
import static org.springframework.http.HttpStatus.*;

/** The tenant's SSO providers; Admin and Owner only. */
@RestController
@RequestMapping("/sso")
@PreAuthorize("hasAnyAuthority('ADMIN', 'OWNER')")
@RequiredArgsConstructor
public class SSOConfigController {
    private final SSOConfigService ssoConfigService;
    private final SSODomainVerificationService domainVerificationService;
    private final ApiServiceAudit apiServiceAudit;

    /**
     * Get list of enabled SSO providers - used by login components
     * Returns list of configured and enabled providers with their client IDs
     */
    @GetMapping("/providers")
    @ResponseStatus(OK)
    public List<SSOConfigStatusResponse> getEnabledProviders() {
        return ssoConfigService.getEnabledProviders();
    }

    /**
     * Get list of available SSO providers - used by admin dropdowns
     * Returns all providers that have strategy implementations
     */
    @GetMapping("/providers/available")
    @ResponseStatus(OK)
    public List<SSOProviderInfo> getAvailableProviders() {
        return ssoConfigService.getAvailableProviders();
    }

    /**
     * Get full SSO configuration for admin forms
     */
    @GetMapping("/{provider}")
    @ResponseStatus(OK)
    @Audited(action = SSO_CONFIG_SECRET_VIEW, targetId = "#provider", condition = "#result.clientSecret != null")
    public SSOConfigResponse getConfig(@PathVariable String provider) {
        return ssoConfigService.getConfig(provider);
    }

    @PostMapping("/{provider}")
    @ResponseStatus(CREATED)
    public SSOConfigResponse saveConfig(@PathVariable String provider, @Valid @RequestBody SSOConfigRequest request) {
        return setConfig(provider, request);
    }

    @PutMapping("/{provider}")
    @ResponseStatus(OK)
    public SSOConfigResponse updateConfig(@PathVariable String provider, @Valid @RequestBody SSOConfigRequest request) {
        return setConfig(provider, request);
    }

    private SSOConfigResponse setConfig(String provider, SSOConfigRequest request) {
        return apiServiceAudit.setSsoConfig(provider, request, () -> ssoConfigService.isNewConfig(provider),
                () -> ssoConfigService.upsertConfig(provider, request));
    }

    /**
     * Checks the DNS TXT record of one allowed domain and marks the domain verified when it is there.
     */
    @PostMapping("/{provider}/domains/verify")
    @ResponseStatus(OK)
    public SSODomainVerificationResponse verifyDomain(@PathVariable String provider,
                                                      @Valid @RequestBody SSODomainVerifyRequest request) {
        String domain = request.getDomain();
        return apiServiceAudit.verifySsoDomain(provider, domain, () -> domainVerificationService.verify(provider, domain));
    }

    @PatchMapping("/{provider}/toggle")
    @ResponseStatus(NO_CONTENT)
    public void toggleEnabled(@PathVariable String provider, @RequestParam boolean enabled) {
        apiServiceAudit.toggleSsoConfig(provider, isOpenframeLogin(provider), enabled,
                () -> ssoConfigService.toggleEnabled(provider, enabled));
    }

    @DeleteMapping("/{provider}")
    @ResponseStatus(NO_CONTENT)
    public void deleteConfig(@PathVariable String provider) {
        apiServiceAudit.deleteSsoConfig(provider, isOpenframeLogin(provider),
                () -> ssoConfigService.deleteConfig(provider));
    }
}