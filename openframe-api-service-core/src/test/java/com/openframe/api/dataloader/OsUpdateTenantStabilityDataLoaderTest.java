package com.openframe.api.dataloader;

import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.service.rmm.osupdate.OsUpdateTenantStabilityService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateTenantStabilityDataLoaderTest {

    @Mock private OsUpdateTenantStabilityService osUpdateTenantStabilityService;

    @InjectMocks private OsUpdateTenantStabilityDataLoader dataLoader;

    @Test
    void load_severalUpdates_stabilitiesInTheOrderOfTheKeysAndNoneForAnUpdateTheServiceLeftOut() {
        // setup
        List<String> identifiers = List.of("kb-2", "unknown", "kb-1");
        OsUpdateTenantStability stabilityOfOne = OsUpdateTenantStability.builder().ratedDeviceCount(5).build();
        OsUpdateTenantStability stabilityOfTwo = OsUpdateTenantStability.builder().problem(true).build();
        when(osUpdateTenantStabilityService.findTenantStabilities(identifiers))
                .thenReturn(Map.of("kb-1", stabilityOfOne, "kb-2", stabilityOfTwo));

        // execution
        CompletionStage<List<OsUpdateTenantStability>> loaded = dataLoader.load(identifiers);

        // verifications
        assertThat(loaded).isCompletedWithValue(List.of(stabilityOfTwo, OsUpdateTenantStability.NONE, stabilityOfOne));
    }
}
