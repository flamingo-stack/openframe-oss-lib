package com.openframe.api.datafetcher.mdm;

import com.openframe.api.service.mdm.MacEnrollmentLinkService;
import com.openframe.featureflags.MacMdmFlag;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MacEnrollmentDataFetcherFlagTest {

    private static final String MAC_MDM = MacMdmFlag.PREFIX + "." + MacMdmFlag.KEY;
    private static final String WINDOWS_MDM_PROFILES = WindowsMdmProfilesFlag.PREFIX + "." + WindowsMdmProfilesFlag.KEY;

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(MacEnrollmentDataFetcher.class)
            .withBean(MacEnrollmentLinkService.class, () -> mock(MacEnrollmentLinkService.class));

    @Test
    void macMdmMissingOrOff_registersNoMacEnrollment() {
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true")
                .run(context -> assertThat(context).doesNotHaveBean(MacEnrollmentDataFetcher.class));
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true", MAC_MDM + "=false")
                .run(context -> assertThat(context).doesNotHaveBean(MacEnrollmentDataFetcher.class));
    }

    @Test
    void windowsMdmProfilesOff_registersNoMacEnrollmentAsItsStatusIsNotServed() {
        contextRunner.withPropertyValues(MAC_MDM + "=true")
                .run(context -> assertThat(context).doesNotHaveBean(MacEnrollmentDataFetcher.class));
    }

    @Test
    void bothFlagsOn_registersTheMacEnrollment() {
        contextRunner.withPropertyValues(WINDOWS_MDM_PROFILES + "=true", MAC_MDM + "=true")
                .run(context -> assertThat(context).hasSingleBean(MacEnrollmentDataFetcher.class));
    }
}
