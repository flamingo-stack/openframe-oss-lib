package com.openframe.api.datafetcher;

import com.openframe.api.datafetcher.mdm.MdmPlatformDataFetcher;
import com.openframe.api.dto.mdm.MdmPlatform;
import com.openframe.api.dto.mdm.MdmPlatformStatus;
import com.openframe.api.service.mdm.MdmPlatformService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MdmPlatformDataFetcherTest {

    @Mock private MdmPlatformService mdmPlatformService;

    @InjectMocks
    private MdmPlatformDataFetcher dataFetcher;

    @Test
    void mdmPlatforms_returnsThePlatformsOfTheService() {
        // setup
        List<MdmPlatformStatus> platforms = List.of(MdmPlatformStatus.builder()
                .platform(MdmPlatform.WINDOWS)
                .connected(true)
                .enrolledDevices(3)
                .build());
        when(mdmPlatformService.platforms()).thenReturn(platforms);

        // execution / verifications
        assertThat(dataFetcher.mdmPlatforms()).isSameAs(platforms);
    }
}
