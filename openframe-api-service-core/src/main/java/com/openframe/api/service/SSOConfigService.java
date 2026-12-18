package com.openframe.api.service;

import com.openframe.api.config.SSOProperties;
import com.openframe.api.dto.SSOConfigRequest;
import com.openframe.api.dto.SSOConfigResponse;
import com.openframe.api.dto.SSOConfigStatusResponse;
import com.openframe.api.dto.SSOProviderInfo;
import com.openframe.api.mapper.SSOConfigMapper;
import com.openframe.api.service.processor.SSOConfigProcessor;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.email.EmailDomainPolicy;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.data.repository.sso.SSOConfigRepository;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import static com.openframe.data.document.audit.AuditAction.SSO_CONFIG_SET;
import static com.openframe.data.document.audit.AuditDetailKey.ALLOWED_DOMAINS;
import static com.openframe.data.document.audit.AuditDetailKey.AUTO_PROVISION_USERS;
import static com.openframe.data.document.audit.AuditDetailKey.CLIENT_ID;
import static com.openframe.data.document.audit.AuditDetailKey.MS_TENANT_ID;
import static com.openframe.data.document.sso.SSOConfig.OPENFRAME_PROVIDER;
import static java.lang.Boolean.TRUE;

@Slf4j
@Service
@RequiredArgsConstructor
@Validated
public class SSOConfigService {
    private final SSOConfigRepository ssoConfigRepository;
    private final EncryptionService encryptionService;
    private final SSOProperties ssoProperties;
    private final SSOConfigProcessor ssoConfigProcessor;
    private final SSOConfigMapper ssoConfigMapper;
    private final DomainValidationService domainValidationService;
    private final EmailDomainPolicy emailDomainPolicy;
    private final SSODomainVerificationService domainVerificationService;

    private static final String MICROSOFT = "microsoft";
    private static final String SETTINGS_NOT_IN_CHANGES = "(#result?.created() == false ? null : #request)";

    /**
     * Get list of enabled SSO providers - used by login components
     */
    public List<SSOConfigStatusResponse> getEnabledProviders() {
        log.debug("Getting enabled SSO providers");

        return ssoConfigRepository.findByEnabledTrue().stream()
                // The built-in login's toggle document is not an external SSO provider.
                .filter(config -> !OPENFRAME_PROVIDER.equals(config.getProvider()))
                .map(config -> SSOConfigStatusResponse.builder()
                        .provider(config.getProvider())
                        .enabled(true)
                        .clientId(config.getClientId())
                        .build())
                .toList();
    }

    public List<SSOProviderInfo> getAvailableProviders() {
        return ssoProperties.getProviders();
    }

    /**
     * Get full SSO configuration for admin forms
     * Returns complete configuration data including decrypted client secret for editing
     * Always returns a valid response object, even if configuration doesn't exist
     */
    public SSOConfigResponse getConfig(String provider) {
        if (isOpenframeLogin(provider)) {
            return openframeLoginConfig(provider);
        }
        return ssoConfigRepository.findByProvider(provider)
                .map(this::toResponseWithClientSecret)
                .orElse(SSOConfigResponse.builder()
                        .id(null)
                        .provider(provider)
                        .clientId(null)
                        .clientSecret(null)
                        .msTenantId(null)
                        .autoProvisionUsers(false)
                        .enabled(false)
                        .domainVerificationRequired(domainVerificationService.isRequired())
                        .build());
    }

    private SSOConfigResponse toResponseWithClientSecret(SSOConfig config) {
        String clientSecret = ssoConfigMapper.decryptClientSecret(config, encryptionService);
        return toResponse(config, clientSecret);
    }

    private SSOConfigResponse toResponse(SSOConfig config, String clientSecret) {
        SSOConfigResponse response = ssoConfigMapper.toResponse(config, clientSecret);
        response.setDomainVerificationRequired(domainVerificationService.isRequired());
        response.setDomainVerifications(domainVerificationService.describe(config));
        return response;
    }

    private SSOConfigResponse saveConfig(String provider, @Valid SSOConfigRequest request) {
        validateAutoProvision(provider, request);
        SSOConfig config = ssoConfigMapper.toEntity(provider, request, encryptionService);
        domainVerificationService.track(config, List.of());

        SSOConfig savedConfig = ssoConfigRepository.save(config);
        log.info("Successfully created SSO configuration for provider '{}'", provider);

        ssoConfigProcessor.postProcessConfigSaved(savedConfig);
        return toResponse(savedConfig, request.getClientSecret());
    }

    public boolean deleteConfig(String provider) {
        boolean passwordLogin = isOpenframeLogin(provider);
        return ssoConfigRepository.findByProvider(passwordLogin ? OPENFRAME_PROVIDER : provider)
                .map(config -> {
                    ssoConfigRepository.delete(config);
                    log.info("Successfully deleted SSO configuration for provider '{}'", provider);

                    ssoConfigProcessor.postProcessConfigDeleted(config);
                    return !passwordLogin || !config.isEnabled();
                })
                .orElse(false);
    }

    public record SavedConfig(SSOConfigResponse response, boolean created) {
    }

    @Audited(action = SSO_CONFIG_SET, targetId = "#provider", targetName = "#provider",
            details = {
                    @AuditDetail(key = CLIENT_ID, value = SETTINGS_NOT_IN_CHANGES + "?.clientId"),
                    @AuditDetail(key = MS_TENANT_ID, value = SETTINGS_NOT_IN_CHANGES + "?.msTenantId"),
                    @AuditDetail(key = AUTO_PROVISION_USERS, value = SETTINGS_NOT_IN_CHANGES + "?.autoProvisionUsers"),
                    @AuditDetail(key = ALLOWED_DOMAINS, value = SETTINGS_NOT_IN_CHANGES + "?.allowedDomains")})
    public SavedConfig upsertConfig(String provider, @Valid SSOConfigRequest request) {
        return ssoConfigRepository.findByProvider(provider)
                .map(existingConfig -> {
                    validateAutoProvision(provider, request);
                    List<String> previousDomains = existingConfig.getAllowedDomains();
                    ssoConfigMapper.updateEntity(existingConfig, request, encryptionService);
                    domainVerificationService.track(existingConfig, previousDomains);
                    SSOConfig savedConfig = ssoConfigRepository.save(existingConfig);
                    log.info("Successfully updated SSO configuration for provider '{}'", provider);

                    ssoConfigProcessor.postProcessConfigSaved(savedConfig);

                    return new SavedConfig(toResponse(savedConfig, request.getClientSecret()), false);
                })
                .orElseGet(() -> {
                    log.info("SSO configuration for provider '{}' not found. Creating new one.", provider);
                    return new SavedConfig(saveConfig(provider, request), true);
                });
    }

    public boolean toggleEnabled(String provider, boolean enabled) {
        if (isOpenframeLogin(provider)) {
            return toggleOpenframeLogin(enabled);
        }
        return ssoConfigRepository.findByProvider(provider)
                .map(config -> {
                    boolean changed = config.isEnabled() != enabled;
                    config.setEnabled(enabled);
                    SSOConfig savedConfig = ssoConfigRepository.save(config);
                    log.info("Successfully {} SSO configuration for provider '{}'",
                            enabled ? "enabled" : "disabled", provider);

                    ssoConfigProcessor.postProcessConfigToggled(savedConfig);
                    return changed;
                })
                .orElse(false);
    }

    /**
     * The built-in OpenFrame (password) login has no client credentials — its config document
     * exists purely as the per-tenant on/off switch, so unlike external providers the toggle
     * creates the document on first use. No document means enabled.
     */
    private boolean toggleOpenframeLogin(boolean enabled) {
        Optional<SSOConfig> stored = ssoConfigRepository.findByProvider(OPENFRAME_PROVIDER);
        boolean enabledBefore = stored.map(SSOConfig::isEnabled).orElse(true);
        SSOConfig config = stored.orElseGet(() -> {
            SSOConfig created = new SSOConfig();
            created.setProvider(OPENFRAME_PROVIDER);
            return created;
        });
        config.setEnabled(enabled);
        SSOConfig savedConfig = ssoConfigRepository.save(config);
        log.info("Successfully {} OpenFrame login", enabled ? "enabled" : "disabled");

        ssoConfigProcessor.postProcessConfigToggled(savedConfig);
        return enabledBefore != enabled;
    }

    private SSOConfigResponse openframeLoginConfig(String requestedProvider) {
        boolean enabled = ssoConfigRepository.findByProvider(OPENFRAME_PROVIDER)
                .map(SSOConfig::isEnabled)
                .orElse(true);
        return SSOConfigResponse.builder()
                .provider(requestedProvider)
                .enabled(enabled)
                .build();
    }

    /**
     * The built-in login answers under both ids: canonical {@code openframe-sso} (what discovery
     * reports and what the toggle document stores) and the {@code openframe} alias some frontends
     * use. Without the alias, {@code GET /sso/openframe} fell through to the generic "no config"
     * fallback and misreported the enabled-by-default login as disabled.
     * <p>
     * TODO: once the new mobile app version is released and "openframe" becomes the canonical id
     * (see {@link SSOConfig#OPENFRAME_PROVIDER}), remove this alias handling.
     */
    public static boolean isOpenframeLogin(String provider) {
        return OPENFRAME_PROVIDER.equals(provider) || "openframe".equals(provider);
    }

    private void validateAutoProvision(String provider, SSOConfigRequest request) {
        boolean isMicrosoft = MICROSOFT.equals(provider);
        boolean wantsAutoProvision = TRUE.equals(request.getAutoProvisionUsers());

        List<String> normalized = normalizeDomains(request.getAllowedDomains());
        domainValidationService.validateGenericPublicDomain(normalized);
        emailDomainPolicy.ensureDomainsAllowed(normalized);
        if (!domainVerificationService.isRequired()) {
            // With verification on, a new domain starts as pending and has no effect, so the question
            // is asked at verification instead, once control of the domain is proven.
            domainValidationService.validateExists(normalized);
        }

        request.setAllowedDomains(normalized);

        if (wantsAutoProvision && normalized.isEmpty()) {
            throw new BadRequestException("allowedDomains must contain at least one domain when autoProvisionUsers is true.");
        }

        if (isMicrosoft && wantsAutoProvision && !StringUtils.hasText(request.getMsTenantId())) {
            throw new BadRequestException("autoProvisionUsers can be true only for Microsoft single-tenant apps (msTenantId is required).");
        }
    }

    private List<String> normalizeDomains(List<String> domains) {
        if (domains == null) return List.of();
        return domains.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(StringUtils::hasText)
                .map(domain -> domain.toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }
} 