package com.openframe.authz.service.sso;

import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.core.sso.SsoDomainVerificationProperties;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.data.document.tenant.SSOPerTenantConfig;
import com.openframe.data.repository.tenant.SSOPerTenantConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.*;

import static com.openframe.core.crypto.service.SecretPurpose.SSO_CLIENT_SECRET;
import static com.openframe.core.exception.AuthErrorCode.PASSWORD_LOGIN_DISABLED;


@Slf4j
@Service
@RequiredArgsConstructor
public class SSOConfigService {

    private final SSOPerTenantConfigRepository ssoPerTenantConfigRepository;
    private final EncryptionService encryptionService;
    private final List<DefaultProviderConfig> defaultProviderConfigs;
    private final SsoDomainVerificationProperties domainVerificationProperties;

    /**
     * Get ACTIVE SSO configuration by tenant and provider.
     */
    public Optional<SSOPerTenantConfig> getSSOConfig(String tenantId, String provider) {
        return ssoPerTenantConfigRepository.findFirstByTenantIdAndProviderAndEnabledTrue(tenantId, provider);
    }

    /**
     * Get effective ACTIVE SSO configuration for a tenant and provider.
     * Falls back to global properties-based SSO config if tenant-specific config is absent.
     */
    public Optional<SSOConfig> getEffectiveSSOConfig(String tenantId, String provider) {
        Optional<SSOPerTenantConfig> perTenant = getSSOConfig(tenantId, provider);
        if (perTenant.isPresent()) {
            return Optional.of(perTenant.get());
        }
        return defaultProviderConfigs.stream()
                .filter(cfg -> cfg.providerId().equalsIgnoreCase(provider))
                .findFirst()
                .flatMap(cfg -> buildFromDefaults(provider, cfg));
    }

    private Optional<SSOConfig> buildFromDefaults(String provider, DefaultProviderConfig defaults) {
        if (!defaults.isConfigured()) {
            return Optional.empty();
        }
        SSOConfig cfg = new SSOConfig();
        cfg.setProvider(provider);
        cfg.setClientId(defaults.getDefaultClientId());
        // Built in memory and never stored: the secret stays as configured, no tenant key is involved
        cfg.setClientSecret(defaults.getDefaultClientSecret());
        cfg.setTeamId(defaults.getDefaultTeamId());
        cfg.setKeyId(defaults.getDefaultKeyId());
        cfg.setEnabled(true);
        return Optional.of(cfg);
    }

    /**
     * Get ACTIVE SSO configurations for a tenant (independent of provider).
     * Active = enabled + non-empty clientId/clientSecret.
     */
    public List<SSOPerTenantConfig> getActiveForTenant(String tenantId) {
        return ssoPerTenantConfigRepository.findByTenantIdAndEnabledTrue(tenantId);
    }

    /**
     * Get effective providers for tenant: union of active per-tenant providers and available defaults from properties.
     */
    public List<String> getEffectiveProvidersForTenant(String tenantId) {
        Set<String> result = new LinkedHashSet<>();
        getActiveForTenant(tenantId).forEach(cfg -> result.add(cfg.getProvider().toLowerCase(Locale.ROOT)));
        result.addAll(getDefaultProviders());

        // The built-in login's toggle document is not an OIDC provider.
        result.remove(SSOConfig.OPENFRAME_PROVIDER);

        return List.copyOf(result);
    }

    /**
     * Providers the tenant configured with its own app — active per-tenant configs only, no
     * defaults and no built-in login toggle.
     */
    public List<String> getCustomProvidersForTenant(String tenantId) {
        return getActiveForTenant(tenantId).stream()
                .map(cfg -> cfg.getProvider().toLowerCase(Locale.ROOT))
                .filter(provider -> !SSOConfig.OPENFRAME_PROVIDER.equals(provider))
                .distinct()
                .toList();
    }

    /**
     * Whether the built-in OpenFrame (password) login is enabled for the tenant. Controlled by a
     * pseudo-provider document ({@link SSOConfig#OPENFRAME_PROVIDER}) in {@code sso_configs};
     * absence means enabled — the toggle only ever opts a tenant out.
     */
    public boolean isOpenframeLoginEnabled(String tenantId) {
        return ssoPerTenantConfigRepository
                .findFirstByTenantIdAndProvider(tenantId, SSOConfig.OPENFRAME_PROVIDER)
                .map(SSOConfig::isEnabled)
                .orElse(true);
    }

    /**
     * Called by the paths that sign in with, reset or set an OpenFrame password on invitation.
     */
    public void refuseUnlessOpenframeLoginEnabled(String tenantId) {
        if (!isOpenframeLoginEnabled(tenantId)) {
            throw new AuthFlowException(PASSWORD_LOGIN_DISABLED, PASSWORD_LOGIN_DISABLED.getMessage());
        }
    }

    public List<String> getDefaultProviders() {
        return defaultProviderConfigs.stream()
                .filter(DefaultProviderConfig::isConfigured)
                .map(cfg -> cfg.providerId().toLowerCase(Locale.ROOT))
                .toList();
    }


    /**
     * Find enabled, auto-provisioning SSO config by email domain (lowercased).
     */
    public Optional<SSOPerTenantConfig> findAutoProvisionByDomain(String domain) {
        if (!StringUtils.hasText(domain)) {
            return Optional.empty();
        }
        String normalized = domain.toLowerCase(Locale.ROOT);
        return ssoPerTenantConfigRepository.findByAllowedDomainsIn(List.of(normalized)).stream()
                .filter(SSOPerTenantConfig::isEnabled)
                .filter(SSOPerTenantConfig::isAutoProvisionUsers)
                .filter(config -> countsAtSignIn(config, normalized))
                .findFirst();
    }

    private boolean countsAtSignIn(SSOConfig config, String domain) {
        if (!domainVerificationProperties.isEnabled()) {
            return true;
        }
        return effectiveAllowedDomains(config).contains(domain);
    }

    /**
     * The config's allowed domains that count at sign-in: with domain verification on, a domain the
     * tenant has not proven control of yet is left out.
     */
    public List<String> effectiveAllowedDomains(SSOConfig config) {
        boolean verificationRequired = domainVerificationProperties.isEnabled();
        return config.effectiveDomains(verificationRequired).stream()
                .map(allowed -> allowed.toLowerCase(Locale.ROOT))
                .toList();
    }

    /**
     * Client secret ready for use: a stored tenant config is decrypted with its tenant's key, a default from
     * properties comes back as configured
     */
    public String getDecryptedClientSecret(SSOConfig config) {
        if (config.getClientSecret() == null) {
            return null;
        }
        if (!(config instanceof SSOPerTenantConfig)) {
            return config.getClientSecret();
        }
        String tenantId = config.getTenantId();
        String storedSecret = config.getClientSecret();
        EncryptionContext context = EncryptionContext.forTenant(tenantId, SSO_CLIENT_SECRET);
        return encryptionService.decrypt(storedSecret, context);
    }
}