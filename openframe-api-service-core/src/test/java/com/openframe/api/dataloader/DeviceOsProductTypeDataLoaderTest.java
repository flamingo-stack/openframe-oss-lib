package com.openframe.api.dataloader;

import com.openframe.api.service.rmm.osupdate.DeviceOsStateService;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceOsProductTypeDataLoaderTest {

    @Mock private DeviceOsStateService deviceOsStateService;

    @InjectMocks private DeviceOsProductTypeDataLoader dataLoader;

    @Test
    void load_severalDevices_typesInTheOrderOfTheKeysAndNullWithoutStateOrType() {
        // setup
        List<String> machineIds = List.of("server-1", "no-state", "not-reported", "workstation-1");
        when(deviceOsStateService.listDeviceOsStates(machineIds)).thenReturn(List.of(
                DeviceOsState.builder().machineId("workstation-1").osProductType(OsProductType.WORKSTATION).build(),
                DeviceOsState.builder().machineId("not-reported").build(),
                DeviceOsState.builder().machineId("server-1").osProductType(OsProductType.SERVER).build()));

        // execution
        CompletionStage<List<OsProductType>> loaded = dataLoader.load(machineIds);

        // verifications
        assertThat(loaded).isCompletedWithValue(
                Arrays.asList(OsProductType.SERVER, null, null, OsProductType.WORKSTATION));
    }
}
