package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnLeftOutDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnLeftOutReason;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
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
        OsUpdatePolicyTurnOnTargetResponse expectedTarget = OsUpdatePolicyTurnOnTargetResponse.builder()
                .osUpdatePolicy(storedPolicyResponse)
                .addedMachineIds(ADDED_MACHINE_IDS)
                .addedDeviceCount(2)
                .build();

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan);

        // verifications
        assertThat(preview.getTargets()).containsExactly(expectedTarget);
        assertThat(preview.getLeftOutDevices()).isEmpty();
    }

    @Test
    void toPreviewResponse_newPolicyTarget_theNewPolicyWithoutAStoredOne() {
        // setup
        OsUpdatePolicy newPolicy = OsUpdatePolicy.builder()
                .name("Workstations")
                .enabled(true)
                .machineIds(ADDED_MACHINE_IDS)
                .build();
        OsUpdatePolicyResponse newPolicyResponse = osUpdatePolicyResponseMapper.toResponse(newPolicy);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(List.of(target(newPolicy)), NO_DEVICE, NO_DEVICE);
        OsUpdatePolicyTurnOnTargetResponse expectedTarget = OsUpdatePolicyTurnOnTargetResponse.builder()
                .newPolicy(newPolicyResponse)
                .addedMachineIds(ADDED_MACHINE_IDS)
                .addedDeviceCount(2)
                .build();

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan);

        // verifications
        assertThat(preview.getTargets()).containsExactly(expectedTarget);
    }

    @Test
    void toPreviewResponse_leftOutDevices_theNotManageableFirstEachWithItsReasonAndManageability() {
        // setup
        OsUpdateManageability manageable =
                OsUpdateManageability.builder().state(OsUpdateManageabilityState.MANAGEABLE).build();
        OsUpdateManageability notManageable = OsUpdateManageability.builder()
                .state(OsUpdateManageabilityState.NOT_MANAGEABLE).reasons(List.of("WSUS")).build();
        DeviceOsState deviceOfAnOldAgent =
                DeviceOsState.builder().machineId("machine-1").manageability(manageable).build();
        DeviceOsState notManageableDevice =
                DeviceOsState.builder().machineId("machine-2").manageability(notManageable).build();
        DeviceOsState deviceWithoutManageability = DeviceOsState.builder().machineId("machine-3").build();
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(NO_TARGET,
                List.of(notManageableDevice, deviceWithoutManageability), List.of(deviceOfAnOldAgent));
        List<OsUpdatePolicyTurnOnLeftOutDeviceResponse> expectedLeftOutDevices = List.of(
                leftOut("machine-2", OsUpdatePolicyTurnOnLeftOutReason.NOT_MANAGEABLE, notManageable),
                leftOut("machine-3", OsUpdatePolicyTurnOnLeftOutReason.NOT_MANAGEABLE, null),
                leftOut("machine-1", OsUpdatePolicyTurnOnLeftOutReason.PRODUCT_TYPE_NOT_REPORTED, manageable));

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan);

        // verifications
        assertThat(preview.getLeftOutDevices()).containsExactlyElementsOf(expectedLeftOutDevices);
        assertThat(preview.getTargets()).isEmpty();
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

    private static OsUpdatePolicyTurnOnLeftOutDeviceResponse leftOut(String machineId,
                                                                     OsUpdatePolicyTurnOnLeftOutReason reason,
                                                                     OsUpdateManageability manageability) {
        return OsUpdatePolicyTurnOnLeftOutDeviceResponse.builder()
                .machineId(machineId)
                .reason(reason)
                .manageability(manageability)
                .build();
    }
}
