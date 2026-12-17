package com.openframe.api.datafetcher.mdm;

import com.openframe.api.datafetcher.WindowsMdmProfileDataFetcher;
import com.openframe.api.dataloader.WindowsMdmEnrollmentCountDataLoader;
import com.openframe.api.service.mdm.MdmPlatformService;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WindowsMdmDataFetchersFlagTest {

    private static final String WINDOWS_MDM = WindowsMdmProfilesFlag.PREFIX + "." + WindowsMdmProfilesFlag.KEY;
    private static final List<Class<?>> WINDOWS_MDM_BEANS = List.of(
            DeviceLockDataFetcher.class, DeviceWipeDataFetcher.class, LockScreenMessageDataFetcher.class,
            MachineMdmDataFetcher.class, MdmDeviceEventDataFetcher.class, MdmPlatformDataFetcher.class,
            MdmUserDataFetcher.class, RecoveryKeyDataFetcher.class, WindowsDiskEncryptionDataFetcher.class,
            WindowsMdmProfileDataFetcher.class, WindowsMdmEnrollmentCountDataLoader.class);

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(WINDOWS_MDM_BEANS.toArray(Class<?>[]::new));

    @Test
    void windowsMdmOff_registersNoWindowsMdmBean() {
        contextRunner.withPropertyValues(WINDOWS_MDM + "=false").run(context -> {
            assertThat(context).hasNotFailed();
            WINDOWS_MDM_BEANS.forEach(bean -> assertThat(context).doesNotHaveBean(bean));
        });
    }

    @Test
    void windowsMdmMissing_registersNoWindowsMdmBean() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            WINDOWS_MDM_BEANS.forEach(bean -> assertThat(context).doesNotHaveBean(bean));
        });
    }

    @Test
    void windowsMdmOn_registersTheWindowsMdmBeans() {
        new ApplicationContextRunner()
                .withUserConfiguration(MdmPlatformDataFetcher.class)
                .withBean(MdmPlatformService.class, () -> mock(MdmPlatformService.class))
                .withPropertyValues(WINDOWS_MDM + "=true")
                .run(context -> assertThat(context).hasSingleBean(MdmPlatformDataFetcher.class));
    }
}
