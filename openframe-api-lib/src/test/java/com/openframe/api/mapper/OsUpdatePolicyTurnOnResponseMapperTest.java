package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.api.dto.rmm.osupdate.OsUpdateNotManageableDeviceResponse;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyTurnOnResponseMapperTest {

    private static final Instant CREATED_AT = Instant.parse("2026-10-20T12:00:00Z");
    private static final List<String> ADDED_MACHINE_IDS = List.of("machine-3", "machine-4");
    private static final List<DeviceOsState> NO_DEVICE = List.of();
    private static final Map<String, List<String>> NO_STORED_POLICY = Map.of();
    private static final List<OsUpdatePolicyTurnOnTarget> NO_TARGET = List.of();

    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper = new OsUpdatePolicyResponseMapper();
    private final OsUpdatePolicyTurnOnResponseMapper osUpdatePolicyTurnOnResponseMapper =
            new OsUpdatePolicyTurnOnResponseMapper(osUpdatePolicyResponseMapper);

    @Test
    void toPreviewResponse_storedPolicyTarget_thePolicyWithTheDevicesItNamesNowAndTheNumberOfAddedDevices() {
        // setup
        OsUpdatePolicy storedPolicy = OsUpdatePolicy.builder()
                .id("policy-1")
                .name("Laptops")
                .createdAt(CREATED_AT)
                .build();
        List<String> namedMachineIds = List.of("machine-1");
        Map<String, List<String>> machineIdsByPolicyId =
                Map.of("policy-1", namedMachineIds, "policy-2", List.of("machine-9"));
        OsUpdatePolicyResponse storedPolicyResponse =
                osUpdatePolicyResponseMapper.toResponse(storedPolicy, namedMachineIds);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(List.of(target(storedPolicy)), NO_DEVICE, NO_DEVICE);
        OsUpdatePolicyTurnOnTargetResponse targetOfTheStoredPolicy = OsUpdatePolicyTurnOnTargetResponse.builder()
                .osUpdatePolicy(storedPolicyResponse)
                .addedDeviceCount(2)
                .addedMachineIds(ADDED_MACHINE_IDS)
                .build();
        OsUpdatePolicyTurnOnPreviewResponse expected = OsUpdatePolicyTurnOnPreviewResponse.builder()
                .targets(List.of(targetOfTheStoredPolicy))
                .notManageableDeviceCount(0)
                .notManageableDevices(List.of())
                .productTypeNotReportedDeviceCount(0)
                .build();

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, machineIdsByPolicyId);

        // verifications
        assertThat(preview).isEqualTo(expected);
    }

    @Test
    void toPreviewResponse_storedPolicyTargetThatNamesNoDevice_thePolicyWithoutADevice() {
        // setup
        OsUpdatePolicy storedPolicy = OsUpdatePolicy.builder().id("policy-1").name("Laptops").build();
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(List.of(target(storedPolicy)), NO_DEVICE, NO_DEVICE);

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, NO_STORED_POLICY);

        // verifications
        assertThat(preview.getTargets())
                .extracting(OsUpdatePolicyTurnOnTargetResponse::getOsUpdatePolicy)
                .extracting(OsUpdatePolicyResponse::getMachineIds)
                .containsExactly(List.of());
    }

    @Test
    void toPreviewResponse_newPolicyTarget_theNewPolicyWithoutAStoredOneAndTheNumberOfAddedDevices() {
        // setup
        OsUpdatePolicy newPolicy = OsUpdatePolicy.builder()
                .name("Workstations")
                .enabled(true)
                .build();
        OsUpdatePolicyResponse newPolicyResponse =
                osUpdatePolicyResponseMapper.toResponse(newPolicy, ADDED_MACHINE_IDS);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(List.of(target(newPolicy)), NO_DEVICE, NO_DEVICE);
        OsUpdatePolicyTurnOnTargetResponse targetOfTheNewPolicy = OsUpdatePolicyTurnOnTargetResponse.builder()
                .newPolicy(newPolicyResponse)
                .addedDeviceCount(2)
                .addedMachineIds(ADDED_MACHINE_IDS)
                .build();

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, NO_STORED_POLICY);

        // verifications
        assertThat(preview.getTargets()).containsExactly(targetOfTheNewPolicy);
    }

    @Test
    void toPreviewResponse_leftOutDevices_theNotManageableOnesWithTheirReasonsAndTheNumberWithoutAProductType() {
        // setup
        OsUpdateManageability managedByWsus = OsUpdateManageability.builder()
                .state(OsUpdateManageabilityState.NOT_MANAGEABLE)
                .reasons(List.of("WSUS", "GROUP_POLICY"))
                .build();
        DeviceOsState notManageableDevice = DeviceOsState.builder()
                .machineId("machine-1").manageability(managedByWsus).osUpdateInstall(true).build();
        DeviceOsState otherNotManageableDevice =
                DeviceOsState.builder().machineId("machine-2").osUpdateInstall(true).build();
        DeviceOsState deviceOfAnOldAgent = DeviceOsState.builder().machineId("machine-3").build();
        List<DeviceOsState> notManageableDeviceOsStates = List.of(notManageableDevice, otherNotManageableDevice);
        List<DeviceOsState> productTypeNotReportedDeviceOsStates = List.of(deviceOfAnOldAgent);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                plan(NO_TARGET, notManageableDeviceOsStates, productTypeNotReportedDeviceOsStates);
        OsUpdatePolicyTurnOnPreviewResponse expected = OsUpdatePolicyTurnOnPreviewResponse.builder()
                .targets(List.of())
                .notManageableDeviceCount(2)
                .notManageableDevices(List.of(
                        OsUpdateNotManageableDeviceResponse.builder()
                                .machineId("machine-1").reasons(List.of("WSUS", "GROUP_POLICY")).build(),
                        OsUpdateNotManageableDeviceResponse.builder()
                                .machineId("machine-2").reasons(List.of()).build()))
                .productTypeNotReportedDeviceCount(1)
                .build();

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, NO_STORED_POLICY);

        // verifications
        assertThat(preview).isEqualTo(expected);
    }

    @Test
    void toPreviewResponse_deviceWhoseAgentCannotInstallOsUpdates_itsReasonsAndAgentCannotInstall() {
        // setup
        OsUpdateManageability managedByWsus = OsUpdateManageability.builder()
                .state(OsUpdateManageabilityState.NOT_MANAGEABLE)
                .reasons(List.of("WSUS"))
                .build();
        DeviceOsState notManageableOfAnOldAgent =
                DeviceOsState.builder().machineId("machine-1").manageability(managedByWsus).build();
        DeviceOsState manageableOfAnOldAgent = DeviceOsState.builder().machineId("machine-2").build();
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                plan(NO_TARGET, List.of(notManageableOfAnOldAgent, manageableOfAnOldAgent), List.of());

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview =
                osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, NO_STORED_POLICY);

        // verifications
        assertThat(preview.getNotManageableDevices()).containsExactly(
                OsUpdateNotManageableDeviceResponse.builder()
                        .machineId("machine-1").reasons(List.of("WSUS", "AGENT_CANNOT_INSTALL")).build(),
                OsUpdateNotManageableDeviceResponse.builder()
                        .machineId("machine-2").reasons(List.of("AGENT_CANNOT_INSTALL")).build());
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
