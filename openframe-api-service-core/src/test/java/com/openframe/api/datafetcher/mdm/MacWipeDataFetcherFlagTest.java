package com.openframe.api.datafetcher.mdm;

import com.openframe.api.service.mdm.DeviceWipeService;
import com.openframe.featureflags.MacMdmFlag;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MacWipeDataFetcherFlagTest {

    private static final String MAC_MDM = MacMdmFlag.PREFIX + "." + MacMdmFlag.KEY;
    private static final String WINDOWS_MDM_PROFILES = WindowsMdmProfilesFlag.PREFIX + "." + WindowsMdmProfilesFlag.KEY;

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(MacWipeDataFetcher.class)
            .withBean(DeviceWipeService.class, () -> mock(DeviceWipeService.class));

    @Test
    void macMdmMissingOrOff_registersNoMacWipe() {
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true")
                .run(context -> assertThat(context).doesNotHaveBean(MacWipeDataFetcher.class));
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true", MAC_MDM + "=false")
                .run(context -> assertThat(context).doesNotHaveBean(MacWipeDataFetcher.class));
    }

    @Test
    void windowsMdmProfilesOff_registersNoMacWipeAsItsStatusIsNotServed() {
        contextRunner.withPropertyValues(MAC_MDM + "=true")
                .run(context -> assertThat(context).doesNotHaveBean(MacWipeDataFetcher.class));
    }

    @Test
    void bothFlagsOn_registersTheMacWipe() {
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true", MAC_MDM + "=true")
                .run(context -> assertThat(context).hasSingleBean(MacWipeDataFetcher.class));
    }
}
