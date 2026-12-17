package com.openframe.api.service;

import com.openframe.api.dto.force.request.ForceClientUninstallRequest;
import com.openframe.api.dto.force.response.ForceAgentStatus;
import com.openframe.api.dto.force.response.ForceClientUninstallResponse;
import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A device whose client is too old to receive the uninstall command is still deleted. */
@ExtendWith(MockitoExtension.class)
class ForceClientUninstallUnreachableAgentTest {

    private static final String MACHINE_ID = "mach-42";

    @Mock private MachineRepository machineRepository;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private MachineWriter machineWriter;
    @Mock private DeviceService deviceService;
    @Mock(answer = CALLS_REAL_METHODS) private AuditedMethodRunner auditedMethodRunner;
    @InjectMocks private ForceClientUninstallService service;

    private ForceClientUninstallRequest request;

    @BeforeEach
    void setUp() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setStatus(DeviceStatus.MANAGED);
        request = new ForceClientUninstallRequest();
        request.setMachineIds(List.of(MACHINE_ID));
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
    }

    @Test
    void reproducesBug_CU_17tkuw6g9rb_noRouteReachesTheMachine_deviceDeleted() {
        // setup
        when(deliveryRouter.dispatch(any())).thenReturn(false);

        // execution
        ForceClientUninstallResponse response = service.process(request);

        // verifications
        verify(deviceService).updateStatusByMachineId(MACHINE_ID, DeviceStatus.DELETED);
        assertThat(response.getItems().get(0).getStatus()).isEqualTo(ForceAgentStatus.PROCESSED);
    }
}
