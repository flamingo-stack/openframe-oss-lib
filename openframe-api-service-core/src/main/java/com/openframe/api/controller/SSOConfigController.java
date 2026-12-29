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
import com.openframe.security.access.CallerCustomers;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static com.openframe.api.service.SSOConfigService.isOpenframeLogin;
import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_SECRET_VIEW;
import static org.springframework.http.HttpStatus.*;

/**
 * The tenant's SSO providers; Admin and Owner only. Every change (save, verify a domain, enable or disable, delete) is
 * also refused to a person limited to some customers: sign-in is the same for every customer of the company, so only
 * someone with every customer may change it (design doc #55). Reads are unchanged, and nothing changes with
 * {@code openframe.access.mode} off.
 */
@RequiresPermission(Permissions.SETTINGS_MANAGE)
@RestController
@RequestMapping("/sso")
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
    @RequiresPermission(Permissions.SETTINGS_VIEW)
    public List<SSOConfigStatusResponse> getEnabledProviders() {
        return ssoConfigService.getEnabledProviders();
    }

    /**
     * Get list of available SSO providers - used by admin dropdowns
     * Returns all providers that have strategy implementations
     */
    @GetMapping("/providers/available")
    @ResponseStatus(OK)
    @RequiresPermission(Permissions.SETTINGS_VIEW)
    public List<SSOProviderInfo> getAvailableProviders() {
        return ssoConfigService.getAvailableProviders();
    }

    /**
     * Get full SSO configuration for admin forms
     */
    @GetMapping("/{provider}")
    @ResponseStatus(OK)
    @Audited(action = SSO_CONFIG_SECRET_VIEW, targetId = "#provider", storeIf = "#result.clientSecret != null")
    public SSOConfigResponse getConfig(@PathVariable String provider) {
        return ssoConfigService.getConfig(provider);
    }

    @PostMapping("/{provider}")
    @ResponseStatus(CREATED)
    public SSOConfigResponse saveConfig(@PathVariable String provider, @Valid @RequestBody SSOConfigRequest request) {
        CallerCustomers.requireEveryCustomer();
        return setConfig(provider, request);
    }

    @PutMapping("/{provider}")
    @ResponseStatus(OK)
    public SSOConfigResponse updateConfig(@PathVariable String provider, @Valid @RequestBody SSOConfigRequest request) {
        CallerCustomers.requireEveryCustomer();
        return setConfig(provider, request);
    }

    private SSOConfigResponse setConfig(String provider, SSOConfigRequest request) {
        return ssoConfigService.upsertConfig(provider, request).response();
    }

    /**
     * Checks the DNS TXT record of one allowed domain and marks the domain verified when it is there.
     */
    @PostMapping("/{provider}/domains/verify")
    @ResponseStatus(OK)
    public SSODomainVerificationResponse verifyDomain(@PathVariable String provider,
                                                      @Valid @RequestBody SSODomainVerifyRequest request) {
        CallerCustomers.requireEveryCustomer();
        return domainVerificationService.verify(provider, request.getDomain());
    }

    @PatchMapping("/{provider}/toggle")
    @ResponseStatus(NO_CONTENT)
    public void toggleEnabled(@PathVariable String provider, @RequestParam boolean enabled) {
        CallerCustomers.requireEveryCustomer();
        apiServiceAudit.toggleSsoConfig(provider, isOpenframeLogin(provider), enabled,
                () -> ssoConfigService.toggleEnabled(provider, enabled));
    }

    @DeleteMapping("/{provider}")
    @ResponseStatus(NO_CONTENT)
    public void deleteConfig(@PathVariable String provider) {
        CallerCustomers.requireEveryCustomer();
        apiServiceAudit.deleteSsoConfig(provider, isOpenframeLogin(provider),
                () -> ssoConfigService.deleteConfig(provider));
    }
}