package com.openframe.api.datafetcher.mdm;

import com.openframe.api.service.mdm.DeviceLockService;
import com.openframe.api.service.mdm.UnlockPinService;
import com.openframe.featureflags.MacMdmFlag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MacLockDataFetcherFlagTest {

    private static final String MAC_MDM = MacMdmFlag.PREFIX + "." + MacMdmFlag.KEY;

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(MacLockDataFetcher.class)
            .withBean(DeviceLockService.class, () -> mock(DeviceLockService.class))
            .withBean(UnlockPinService.class, () -> mock(UnlockPinService.class));

    @Test
    void macMdmMissingOrOff_registersNoMacLock() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(MacLockDataFetcher.class));
        contextRunner.withPropertyValues(MAC_MDM + "=false")
                .run(context -> assertThat(context).doesNotHaveBean(MacLockDataFetcher.class));
    }

    @Test
    void macMdmOn_registersTheMacLock() {
        contextRunner.withPropertyValues(MAC_MDM + "=true")
                .run(context -> assertThat(context).hasSingleBean(MacLockDataFetcher.class));
    }
}
