package com.openframe.featureflags;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openframe.data.document.featureflags.FeFeatureFlags;
import com.openframe.data.repository.featureflags.FeFeatureFlagsRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Resolves the effective frontend feature flags by merging DB overrides on top
 * of the yml-configured defaults. Windows profile and Mac MDM availability follow their startup switches.
 * For the other flags:
 * <ol>
 *     <li>If the per-tenant {@link FeFeatureFlags} document contains the key,
 *         that value wins.</li>
 *     <li>Otherwise the value from {@link FeFeatureFlagProperties} is used.</li>
 * </ol>
 *
 * <p>The DB lookup is cached per tenant via Caffeine with a short TTL so the
 * GraphQL query stays cheap on hot paths.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeFeatureFlagService {

    private static final Duration CACHE_TTL = Duration.ofMinutes(5);

    private final FeFeatureFlagProperties properties;
    private final FeFeatureFlagsRepository repository;
    private final TenantIdProvider tenantIdProvider;
    private final WindowsMdmProfilesFlag windowsMdmProfiles;
    private final MacMdmFlag macMdm;

    private final Cache<String, Map<String, Boolean>> overridesCache = Caffeine.newBuilder()
            .expireAfterWrite(CACHE_TTL)
            .build();

    /**
     * Returns the effective flag map (defaults merged with DB overrides).
     * The returned map preserves the insertion order of the yml defaults and
     * appends any override-only keys at the end.
     */
    public Map<String, Boolean> getEffectiveFlags() {
        Map<String, Boolean> merged = new LinkedHashMap<>(properties.getFeFeatureFlag());
        merged.putAll(loadOverrides());
        boolean profilesConfigured = windowsMdmProfiles.isConfigured();
        boolean profilesEnabled = windowsMdmProfiles.isEnabled();
        pinToStartup(merged, WindowsMdmProfilesFlag.KEY, profilesConfigured, profilesEnabled);
        boolean macConfigured = macMdm.isConfigured();
        boolean macEnabled = macMdm.isEnabled();
        pinToStartup(merged, MacMdmFlag.KEY, macConfigured, macEnabled);
        return merged;
    }

    private static void pinToStartup(Map<String, Boolean> flags, String key, boolean configured, boolean enabled) {
        if (configured) {
            flags.put(key, enabled);
        } else {
            flags.remove(key);
        }
    }

    private Map<String, Boolean> loadOverrides() {
        return overridesCache.get(tenantIdProvider.getTenantId(), key -> {
            try {
                return repository.findFirstBy()
                        .map(FeFeatureFlags::getFlags)
                        .filter(m -> !m.isEmpty())
                        .orElse(Collections.emptyMap());
            } catch (Exception e) {
                log.warn("Failed to load fe_feature_flags overrides for tenant {}: {}", key, e.getMessage());
                return Collections.emptyMap();
            }
        });
    }
}
