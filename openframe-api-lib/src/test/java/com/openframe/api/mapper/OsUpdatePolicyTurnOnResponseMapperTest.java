package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyTurnOnResponseMapperTest {

    private static final Instant CREATED_AT = Instant.parse("2026-10-20T12:00:00Z");
    private static final List<String> ADDED_MACHINE_IDS = List.of("machine-3", "machine-4");
    private static final List<DeviceOsState> NO_DEVICE = List.of();
    private static final List<OsUpdatePolicyTurnOnTarget> NO_TARGET = List.of();

    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper = new OsUpdatePolicyResponseMapper();
    private final OsUpdatePolicyTurnOnResponseMapper osUpdatePolicyTurnOnResponseMapper =
            new OsUpdatePolicyTurnOnResponseMapper(osUpdatePolicyResponseMapper);

    @Test
    void toPreviewResponse_storedPolicyTarget_thePolicyWithoutANewOneAndTheNumberOfAddedDevices() {
        // setup
        OsUpdatePolicy storedPolicy = OsUpdatePolicy.builder()
                .id("policy-1")
                .name("Laptops")
                .machineIds(List.of("machine-1"))
                .createdAt(CREATED_AT)
                .build();
        OsUpdatePolicyResponse storedPolicyResponse = osUpdatePolicyResponseMapper.toResponse(storedPolicy);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(List.of(target(storedPolicy)), NO_DEVICE, NO_DEVICE);
        OsUpdatePolicyTurnOnTargetResponse targetOfTheStoredPolicy = OsUpdatePolicyTurnOnTargetResponse.builder()
                .osUpdatePolicy(storedPolicyResponse)
                .addedDeviceCount(2)
                .build();
        OsUpdatePolicyTurnOnPreviewResponse expected = OsUpdatePolicyTurnOnPreviewResponse.builder()
                .targets(List.of(targetOfTheStoredPolicy))
                .notManageableDeviceCount(0)
                .productTypeNotReportedDeviceCount(0)
                .build();

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan);

        // verifications
        assertThat(preview).isEqualTo(expected);
    }

    @Test
    void toPreviewResponse_newPolicyTarget_theNewPolicyWithoutAStoredOneAndTheNumberOfAddedDevices() {
        // setup
        OsUpdatePolicy newPolicy = OsUpdatePolicy.builder()
                .name("Workstations")
                .enabled(true)
                .machineIds(ADDED_MACHINE_IDS)
                .build();
        OsUpdatePolicyResponse newPolicyResponse = osUpdatePolicyResponseMapper.toResponse(newPolicy);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(List.of(target(newPolicy)), NO_DEVICE, NO_DEVICE);
        OsUpdatePolicyTurnOnTargetResponse targetOfTheNewPolicy = OsUpdatePolicyTurnOnTargetResponse.builder()
                .newPolicy(newPolicyResponse)
                .addedDeviceCount(2)
                .build();

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan);

        // verifications
        assertThat(preview.getTargets()).containsExactly(targetOfTheNewPolicy);
    }

    @Test
    void toPreviewResponse_leftOutDevices_theNumberOfNotManageableOnesAndOfThoseWithoutAProductType() {
        // setup
        DeviceOsState notManageableDevice = DeviceOsState.builder().machineId("machine-1").build();
        DeviceOsState otherNotManageableDevice = DeviceOsState.builder().machineId("machine-2").build();
        DeviceOsState deviceOfAnOldAgent = DeviceOsState.builder().machineId("machine-3").build();
        List<DeviceOsState> notManageableDeviceOsStates = List.of(notManageableDevice, otherNotManageableDevice);
        List<DeviceOsState> productTypeNotReportedDeviceOsStates = List.of(deviceOfAnOldAgent);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                plan(NO_TARGET, notManageableDeviceOsStates, productTypeNotReportedDeviceOsStates);
        OsUpdatePolicyTurnOnPreviewResponse expected = OsUpdatePolicyTurnOnPreviewResponse.builder()
                .targets(List.of())
                .notManageableDeviceCount(2)
                .productTypeNotReportedDeviceCount(1)
                .build();

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan);

        // verifications
        assertThat(preview).isEqualTo(expected);
    }

    private static OsUpdatePolicyTurnOnPlan plan(List<OsUpdatePolicyTurnOnTarget> targets,
                                                 List<DeviceOsState> notManageableDeviceOsStates,
                                                 List<DeviceOsState> productTypeNotReportedDeviceOsStates) {
        return OsUpdatePolicyTurnOnPlan.builder()
                .targets(targets)
                .notManageableDeviceOsStates(notManageableDeviceOsStates)
                .productTypeNotReportedDeviceOsStates(productTypeNotReportedDeviceOsStates)
                .build();
    }

    private static OsUpdatePolicyTurnOnTarget target(OsUpdatePolicy osUpdatePolicy) {
        return OsUpdatePolicyTurnOnTarget.builder()
                .osUpdatePolicy(osUpdatePolicy)
                .addedMachineIds(ADDED_MACHINE_IDS)
                .build();
    }
}
