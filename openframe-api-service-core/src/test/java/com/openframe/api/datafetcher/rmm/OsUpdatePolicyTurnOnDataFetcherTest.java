package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnLeftOutDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyTurnOnService;
import com.openframe.data.document.device.Machine;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyTurnOnDataFetcherTest {

    private static final String MACHINE_DATA_LOADER = "machineDataLoader";
    private static final String MACHINE_ID = "machine-1";
    private static final List<String> ORGANIZATION_IDS = List.of("org-1");

    @Mock private OsUpdatePolicyTurnOnService osUpdatePolicyTurnOnService;
    @Mock private DgsDataFetchingEnvironment dgsDataFetchingEnvironment;
    @Mock private DataLoader<String, Machine> machineDataLoader;

    @InjectMocks private OsUpdatePolicyTurnOnDataFetcher osUpdatePolicyTurnOnDataFetcher;

    @Test
    void osUpdatePolicyTurnOnPreview_organizations_previewOfTheServiceForThem() {
        // setup
        OsUpdatePolicyTurnOnPreviewResponse previewOfTheService = new OsUpdatePolicyTurnOnPreviewResponse();
        when(osUpdatePolicyTurnOnService.preview(ORGANIZATION_IDS)).thenReturn(previewOfTheService);

        // execution
        OsUpdatePolicyTurnOnPreviewResponse returned =
                osUpdatePolicyTurnOnDataFetcher.osUpdatePolicyTurnOnPreview(ORGANIZATION_IDS);

        // verifications
        assertThat(returned).isSameAs(previewOfTheService);
    }

    @Test
    void turnOnOsUpdatePolicies_organizations_policiesTheServiceTurnedOnForThem() {
        // setup
        OsUpdatePolicyResponse joinedPolicy = OsUpdatePolicyResponse.builder().id("policy-1").build();
        List<OsUpdatePolicyResponse> joinedPolicies = List.of(joinedPolicy);
        when(osUpdatePolicyTurnOnService.turnOn(ORGANIZATION_IDS)).thenReturn(joinedPolicies);

        // execution
        List<OsUpdatePolicyResponse> returned =
                osUpdatePolicyTurnOnDataFetcher.turnOnOsUpdatePolicies(ORGANIZATION_IDS);

        // verifications
        assertThat(returned).isSameAs(joinedPolicies);
    }

    @Test
    void addedDevices_targetWithADeviceNoLongerInTheTenant_itsOtherDevicesInTheOrderAdded() {
        // setup
        List<String> addedMachineIds = List.of("machine-1", "machine-deleted", "machine-3");
        OsUpdatePolicyTurnOnTargetResponse target =
                OsUpdatePolicyTurnOnTargetResponse.builder().addedMachineIds(addedMachineIds).build();
        Machine firstMachine = machine("machine-1");
        Machine thirdMachine = machine("machine-3");
        List<Machine> loadedMachines = Arrays.asList(firstMachine, null, thirdMachine);
        doReturn(target).when(dgsDataFetchingEnvironment).getSource();
        doReturn(machineDataLoader).when(dgsDataFetchingEnvironment).getDataLoader(MACHINE_DATA_LOADER);
        when(machineDataLoader.loadMany(addedMachineIds)).thenReturn(CompletableFuture.completedFuture(loadedMachines));

        // execution
        CompletableFuture<List<Machine>> addedDevices =
                osUpdatePolicyTurnOnDataFetcher.addedDevices(dgsDataFetchingEnvironment);

        // verifications
        assertThat(addedDevices).isCompletedWithValue(List.of(firstMachine, thirdMachine));
    }

    @Test
    void machine_leftOutDevice_loadedByItsMachineId() {
        // setup
        OsUpdatePolicyTurnOnLeftOutDeviceResponse leftOutDevice =
                OsUpdatePolicyTurnOnLeftOutDeviceResponse.builder().machineId(MACHINE_ID).build();
        Machine machine = machine(MACHINE_ID);
        doReturn(leftOutDevice).when(dgsDataFetchingEnvironment).getSource();
        doReturn(machineDataLoader).when(dgsDataFetchingEnvironment).getDataLoader(MACHINE_DATA_LOADER);
        when(machineDataLoader.load(MACHINE_ID)).thenReturn(CompletableFuture.completedFuture(machine));

        // execution
        CompletableFuture<Machine> found = osUpdatePolicyTurnOnDataFetcher.machine(dgsDataFetchingEnvironment);

        // verifications
        assertThat(found).isCompletedWithValue(machine);
    }

    private static Machine machine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return machine;
    }
}
