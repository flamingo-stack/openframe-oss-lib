package com.openframe.api.dataloader;

import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateDeviceStabilityService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceOsUpdateStabilityDataLoaderTest {

    @Mock private OsUpdateDeviceStabilityService osUpdateDeviceStabilityService;

    @InjectMocks private DeviceOsUpdateStabilityDataLoader dataLoader;

    @Test
    void load_updatesOfTwoDevices_oneReadForAllAndNullForAnUpdateNeverRated() {
        // setup
        OsUpdateStabilityResponse firstOnOne = OsUpdateStabilityResponse.builder().score(9.0).build();
        OsUpdateStabilityResponse firstOnTwo = OsUpdateStabilityResponse.builder().score(3.0).build();
        when(osUpdateDeviceStabilityService.findStabilities(
                Set.of("machine-1", "machine-2"), Set.of("kb-1", "kb-2")))
                .thenReturn(Map.of("machine-1", Map.of("kb-1", firstOnOne), "machine-2", Map.of("kb-1", firstOnTwo)));

        // execution
        CompletionStage<List<OsUpdateStabilityResponse>> loaded = dataLoader.load(List.of(
                key("machine-1", "kb-1"), key("machine-2", "kb-1"), key("machine-1", "kb-2")));

        // verifications
        assertThat(loaded).isCompletedWithValue(Arrays.asList(firstOnOne, firstOnTwo, null));
    }

    @Test
    void load_deviceWithNoRating_null() {
        // setup
        when(osUpdateDeviceStabilityService.findStabilities(Set.of("machine-1"), Set.of("kb-1")))
                .thenReturn(Map.of());

        // execution
        CompletionStage<List<OsUpdateStabilityResponse>> loaded = dataLoader.load(List.of(key("machine-1", "kb-1")));

        // verifications
        assertThat(loaded).isCompletedWithValue(Arrays.asList((OsUpdateStabilityResponse) null));
    }

    private static DeviceOsUpdateStabilityKey key(String machineId, String identifier) {
        return DeviceOsUpdateStabilityKey.builder().machineId(machineId).identifier(identifier).build();
    }
}
