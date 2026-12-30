package com.openframe.api.datafetcher.mdm;

import com.openframe.api.service.mdm.DeviceLockService;
import com.openframe.api.service.mdm.UnlockPinService;
import com.openframe.featureflags.MacMdmFlag;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MacLockDataFetcherFlagTest {

    private static final String MAC_MDM = MacMdmFlag.PREFIX + "." + MacMdmFlag.KEY;
    private static final String WINDOWS_MDM_PROFILES = WindowsMdmProfilesFlag.PREFIX + "." + WindowsMdmProfilesFlag.KEY;

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(MacLockDataFetcher.class)
            .withBean(DeviceLockService.class, () -> mock(DeviceLockService.class))
            .withBean(UnlockPinService.class, () -> mock(UnlockPinService.class));

    @Test
    void macMdmMissingOrOff_registersNoMacLock() {
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true")
                .run(context -> assertThat(context).doesNotHaveBean(MacLockDataFetcher.class));
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true", MAC_MDM + "=false")
                .run(context -> assertThat(context).doesNotHaveBean(MacLockDataFetcher.class));
    }

    @Test
    void windowsMdmProfilesOff_registersNoMacLockAsItsStatusIsNotServed() {
        contextRunner.withPropertyValues(MAC_MDM + "=true")
                .run(context -> assertThat(context).doesNotHaveBean(MacLockDataFetcher.class));
    }

    @Test
    void bothFlagsOn_registersTheMacLock() {
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true", MAC_MDM + "=true")
                .run(context -> assertThat(context).hasSingleBean(MacLockDataFetcher.class));
    }
}
