package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.datafetcher.mdm.MachineMdmDataFetcher;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.service.device.DeviceMdmService;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.data.document.device.Machine;
import graphql.execution.DataFetcherResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MachineMdmDataFetcherTest {

    @Mock private DeviceMdmService deviceMdmService;
    @Mock private WindowsMdmProfileDashboardService profileDashboard;
    @Mock private DgsDataFetchingEnvironment dfe;
    @InjectMocks private MachineMdmDataFetcher dataFetcher;

    @Test
    void mdm_returnsTheMdmOfTheMachineBeingResolved() {
        // setup
        Machine machine = new Machine();
        DeviceMdmResponse mdm = new DeviceMdmResponse();
        when(dfe.getSource()).thenReturn(machine);
        when(deviceMdmService.hasMdm(machine)).thenReturn(true);
        when(deviceMdmService.mdmOf(machine)).thenReturn(mdm);

        // execution
        DataFetcherResult<DeviceMdmResponse> result = dataFetcher.mdm(dfe);

        // verifications
        assertThat(result.getData()).isSameAs(mdm);
        assertThat((Machine) result.getLocalContext()).isSameAs(machine);
    }

    @Test
    void mdm_machineWithoutMdm_isAbsentWithoutBuildingIt() {
        // setup
        Machine machine = new Machine();
        when(dfe.getSource()).thenReturn(machine);
        when(deviceMdmService.hasMdm(machine)).thenReturn(false);

        // execution
        DataFetcherResult<DeviceMdmResponse> result = dataFetcher.mdm(dfe);

        // verifications
        assertThat(result).isNull();
        verify(deviceMdmService, never()).mdmOf(machine);
    }

    @Test
    void profiles_readsTheProfilesOfTheMachineTheMdmBelongsTo() {
        // setup
        Machine machine = new Machine();
        DeviceProfile profile = new DeviceProfile("profile-1", "pc-1", "Camera off", null, null, null);
        when(dfe.getLocalContext()).thenReturn(machine);
        when(profileDashboard.findWindowsDeviceProfiles(machine)).thenReturn(List.of(profile));

        // execution / verifications
        assertThat(dataFetcher.profiles(dfe)).containsExactly(profile);
    }
}
