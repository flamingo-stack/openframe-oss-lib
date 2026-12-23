package com.openframe.api.dataloader;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceOsUpdatePolicyDataLoaderTest {

    @Mock private OsUpdatePolicyService osUpdatePolicyService;
    @InjectMocks private DeviceOsUpdatePolicyDataLoader deviceOsUpdatePolicyDataLoader;

    @Test
    void load_deviceOfNoPolicyAmongThem_policiesInTheOrderAskedWithNullForIt() {
        // setup
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        List<String> machineIds = List.of("machine-none", "machine-1");
        when(osUpdatePolicyService.findPoliciesOfDevices(machineIds))
                .thenReturn(Map.of("machine-1", osUpdatePolicyResponse));

        // execution
        List<OsUpdatePolicyResponse> loaded =
                deviceOsUpdatePolicyDataLoader.load(machineIds).toCompletableFuture().join();

        // verifications
        assertThat(loaded).containsExactly(null, osUpdatePolicyResponse);
    }
}
