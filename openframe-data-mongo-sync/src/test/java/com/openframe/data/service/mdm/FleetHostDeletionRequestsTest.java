package com.openframe.data.service.mdm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.mdm.FleetHostDeletionRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetHostDeletionRequestsTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ENROLLMENT_ID = "enrollment-1";

    @Mock private ToolConnectionRepository toolConnectionRepository;
    @Mock private FleetHostDeletionRepository deletions;
    @InjectMocks private FleetHostDeletionRequests requests;

    @ParameterizedTest
    @EnumSource(value = OsType.class, names = {"WINDOWS", "MAC_OS"})
    void request_pcOrMacWithAFleetHost_queuesTheHost(OsType osType) {
        // setup
        Machine machine = windowsPc();
        machine.setOsType(osType);
        givenFleetConnection("42");

        // execution
        requests.request(machine);

        // verifications
        verify(deletions).request(eq(TENANT_ID), eq(MACHINE_ID), eq(ENROLLMENT_ID), eq(42L), any());
    }

    @Test
    void request_machineOfAnUnknownOs_queuesNothing() {
        // setup
        Machine machine = windowsPc();
        machine.setOsType(null);

        // execution
        requests.request(machine);

        // verifications
        verifyNoInteractions(toolConnectionRepository, deletions);
    }

    @Test
    void request_machineWithoutATenant_queuesNothing() {
        // setup
        Machine machine = windowsPc();
        machine.setTenantId(null);

        // execution
        requests.request(machine);

        // verifications
        verifyNoInteractions(toolConnectionRepository, deletions);
    }

    @Test
    void request_noFleetConnection_queuesNothing() {
        // setup
        when(toolConnectionRepository.findByMachineIdAndToolType(MACHINE_ID, ToolType.FLEET_MDM))
                .thenReturn(Optional.empty());

        // execution
        requests.request(windowsPc());

        // verifications
        verifyNoInteractions(deletions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", ""})
    void request_agentToolIdIsNotAFleetHostId_queuesNothing(String agentToolId) {
        // setup
        givenFleetConnection(agentToolId);

        // execution
        requests.request(windowsPc());

        // verifications
        verifyNoInteractions(deletions);
    }

    @Test
    void request_connectionWithoutAnAgentToolId_queuesNothing() {
        // setup
        givenFleetConnection(null);

        // execution
        requests.request(windowsPc());

        // verifications
        verifyNoInteractions(deletions);
    }

    private void givenFleetConnection(String agentToolId) {
        ToolConnection connection = new ToolConnection();
        connection.setAgentToolId(agentToolId);
        when(toolConnectionRepository.findByMachineIdAndToolType(MACHINE_ID, ToolType.FLEET_MDM))
                .thenReturn(Optional.of(connection));
    }

    private static Machine windowsPc() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setTenantId(TENANT_ID);
        machine.setEnrollmentId(ENROLLMENT_ID);
        machine.setOsType(OsType.WINDOWS);
        return machine;
    }
}
