package com.openframe.data.service.rmm;

import com.openframe.data.service.mdm.FleetHostDeletionRequests;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository;
import com.openframe.data.repository.mdm.MdmDeviceEventRepository;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.config.RetryConfiguration;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.rmm.DeviceOnlineDispatchRepository;
import com.openframe.data.repository.rmm.ScriptScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.ScriptScheduleRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleOnlineDispatchRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsPendingUpdateRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsUpdateHistoryRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.data.retry.OptimisticLockingRetryListener;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import com.openframe.data.service.rmm.software.SoftwareProjectionTrigger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Loads the bean through Spring, so the retry proxy the annotation needs is in place. */
@SpringJUnitConfig(classes = {RetryConfiguration.class, OptimisticLockingRetryListener.class, DeletedMachineCleanup.class})
@MockitoBean(types = {
        ScriptScheduleMachineAssignedRepository.class,
        ScriptScheduleRepository.class,
        DeviceOnlineDispatchRepository.class,
        SoftwareScheduleMachineAssignedRepository.class,
        SoftwareScheduleRepository.class,
        SoftwareScheduleOnlineDispatchRepository.class,
        DeviceSoftwareRepository.class,
        SoftwareProjectionTrigger.class,
        MachineWriter.class,
        DeviceOsStateRepository.class,
        DeviceOsPendingUpdateRepository.class,
        DeviceOsUpdateHistoryRepository.class,
        OsUpdateOnDeviceRepository.class,
        MdmDeviceEventRepository.class,
        WindowsProfileDeviceStatusRepository.class,
        FleetHostDeletionRequests.class
})
class DeletedMachineCleanupRetryTest {

    @MockitoBean private ScheduleMutationTransaction scheduleTransaction;

    @Autowired private DeletedMachineCleanup cleanup;

    @Test
    void markDeleted_transientTransactionErrorOnce_runsTheTransactionAgainAndReturnsItsResult() {
        // setup
        Machine machine = managedMachine();
        LifecycleChange deleted = new LifecycleChange(machine, List.of(), List.of());
        when(scheduleTransaction.<LifecycleChange>run(any()))
                .thenThrow(new TransientDataAccessResourceException("LockTimeout"))
                .thenReturn(deleted);

        // execution
        LifecycleChange result = cleanup.markDeleted(machine);

        // verifications
        assertThat(result).isSameAs(deleted);
        verify(scheduleTransaction, times(2)).run(any());
    }

    @Test
    void markDeleted_writeConflict_isAConflictAndIsNotRunAgain() {
        // setup
        Machine machine = managedMachine();
        when(scheduleTransaction.<LifecycleChange>run(any()))
                .thenThrow(new OptimisticLockingFailureException("WriteConflict"));

        // execution and verifications
        assertThatThrownBy(() -> cleanup.markDeleted(machine)).isInstanceOf(ConflictException.class);
        verify(scheduleTransaction, times(1)).run(any());
    }

    private static Machine managedMachine() {
        Machine machine = new Machine();
        machine.setMachineId("m-1");
        machine.setTenantId("t-1");
        machine.setStatus(DeviceStatus.MANAGED);
        return machine;
    }
}
