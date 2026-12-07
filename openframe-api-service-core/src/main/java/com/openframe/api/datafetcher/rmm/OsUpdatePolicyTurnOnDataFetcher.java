package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnLeftOutDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyTurnOnService;
import com.openframe.data.document.device.Machine;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

@DgsComponent
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyTurnOnDataFetcher {

    private static final String MACHINE_DATA_LOADER = "machineDataLoader";

    private final OsUpdatePolicyTurnOnService osUpdatePolicyTurnOnService;

    @DgsQuery
    public OsUpdatePolicyTurnOnPreviewResponse osUpdatePolicyTurnOnPreview(
            @InputArgument List<String> organizationIds) {
        return osUpdatePolicyTurnOnService.preview(organizationIds);
    }

    @DgsMutation
    public List<OsUpdatePolicyResponse> turnOnOsUpdatePolicies(@InputArgument List<String> organizationIds) {
        return osUpdatePolicyTurnOnService.turnOn(organizationIds);
    }

    // A device that is no longer in the tenant is left out.
    @DgsData(parentType = "OsUpdatePolicyTurnOnTarget", field = "addedDevices")
    public CompletableFuture<List<Machine>> addedDevices(DgsDataFetchingEnvironment dgsDataFetchingEnvironment) {
        OsUpdatePolicyTurnOnTargetResponse osUpdatePolicyTurnOnTargetResponse = dgsDataFetchingEnvironment.getSource();
        List<String> addedMachineIds = osUpdatePolicyTurnOnTargetResponse.getAddedMachineIds();
        DataLoader<String, Machine> machineDataLoader = dgsDataFetchingEnvironment.getDataLoader(MACHINE_DATA_LOADER);
        return machineDataLoader.loadMany(addedMachineIds)
                .thenApply(this::selectExisting);
    }

    @DgsData(parentType = "OsUpdatePolicyTurnOnLeftOutDevice", field = "machine")
    public CompletableFuture<Machine> machine(DgsDataFetchingEnvironment dgsDataFetchingEnvironment) {
        OsUpdatePolicyTurnOnLeftOutDeviceResponse osUpdatePolicyTurnOnLeftOutDeviceResponse =
                dgsDataFetchingEnvironment.getSource();
        DataLoader<String, Machine> machineDataLoader = dgsDataFetchingEnvironment.getDataLoader(MACHINE_DATA_LOADER);
        return machineDataLoader.load(osUpdatePolicyTurnOnLeftOutDeviceResponse.getMachineId());
    }

    private List<Machine> selectExisting(List<Machine> machines) {
        return machines.stream()
                .filter(Objects::nonNull)
                .toList();
    }
}
