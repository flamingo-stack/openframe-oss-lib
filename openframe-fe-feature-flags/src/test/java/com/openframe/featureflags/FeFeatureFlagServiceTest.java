package com.openframe.featureflags;

import com.openframe.data.document.featureflags.FeFeatureFlags;
import com.openframe.data.repository.featureflags.FeFeatureFlagsRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FeFeatureFlagServiceTest {

    private static final String OTHER_FLAG = "os-patching";

    @Mock private FeFeatureFlagsRepository repository;
    @Mock private TenantIdProvider tenantIdProvider;

    @BeforeEach
    void setUp() {
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
    }

    @Test
    void getEffectiveFlags_macMdmOnAtStartup_ignoresTheTenantsOverride() {
        // setup
        FeFeatureFlagService service = serviceStartedWith(Map.of(WindowsMdmProfilesFlag.KEY, true, MacMdmFlag.KEY, true));
        givenOverrides(Map.of(MacMdmFlag.KEY, false, OTHER_FLAG, true));

        // execution
        Map<String, Boolean> flags = service.getEffectiveFlags();

        // verifications
        assertThat(flags).containsEntry(MacMdmFlag.KEY, true).containsEntry(OTHER_FLAG, true);
    }

    @Test
    void getEffectiveFlags_macMdmNotConfigured_dropsTheTenantsOverride() {
        // setup
        FeFeatureFlagService service = serviceStartedWith(Map.of(WindowsMdmProfilesFlag.KEY, true));
        givenOverrides(Map.of(MacMdmFlag.KEY, true));

        // execution
        Map<String, Boolean> flags = service.getEffectiveFlags();

        // verifications
        assertThat(flags).containsEntry(WindowsMdmProfilesFlag.KEY, true).doesNotContainKey(MacMdmFlag.KEY);
    }

    @Test
    void getEffectiveFlags_macMdmWithoutWindowsMdmProfiles_isOff() {
        // setup
        FeFeatureFlagService service = serviceStartedWith(Map.of(MacMdmFlag.KEY, true));
        givenOverrides(Map.of(WindowsMdmProfilesFlag.KEY, true));

        // execution
        Map<String, Boolean> flags = service.getEffectiveFlags();

        // verifications
        assertThat(flags).containsEntry(MacMdmFlag.KEY, false).doesNotContainKey(WindowsMdmProfilesFlag.KEY);
    }

    private FeFeatureFlagService serviceStartedWith(Map<String, Boolean> startupFlags) {
        MockEnvironment environment = new MockEnvironment();
        startupFlags.forEach((key, enabled) ->
                environment.setProperty(WindowsMdmProfilesFlag.PREFIX + "." + key, enabled.toString()));
        FeFeatureFlagProperties properties = new FeFeatureFlagProperties();
        properties.setFeFeatureFlag(startupFlags);
        WindowsMdmProfilesFlag windowsMdmProfiles = new WindowsMdmProfilesFlag(environment);
        MacMdmFlag macMdm = new MacMdmFlag(environment, windowsMdmProfiles);
        return new FeFeatureFlagService(properties, repository, tenantIdProvider, windowsMdmProfiles, macMdm);
    }

    private void givenOverrides(Map<String, Boolean> overrides) {
        FeFeatureFlags stored = new FeFeatureFlags();
        stored.setFlags(overrides);
        when(repository.findFirstBy()).thenReturn(Optional.of(stored));
    }
}
