package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.datafetcher.mdm.MachineMdmDataFetcher;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.service.device.DeviceMdmService;
import com.openframe.data.document.device.Machine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MachineMdmDataFetcherTest {

    @Mock private DeviceMdmService deviceMdmService;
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

        // execution / verifications
        assertThat(dataFetcher.mdm(dfe)).isSameAs(mdm);
    }

    @Test
    void mdm_machineWithoutMdm_isAbsentWithoutBuildingIt() {
        // setup
        Machine machine = new Machine();
        when(dfe.getSource()).thenReturn(machine);
        when(deviceMdmService.hasMdm(machine)).thenReturn(false);

        // execution
        DeviceMdmResponse mdm = dataFetcher.mdm(dfe);

        // verifications
        assertThat(mdm).isNull();
        verify(deviceMdmService, never()).mdmOf(machine);
    }
}
