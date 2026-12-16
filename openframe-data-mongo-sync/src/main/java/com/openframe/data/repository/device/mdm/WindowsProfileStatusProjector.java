package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.Objects;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.Kind.INSTALL;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.Kind.REMOVED;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.Kind.REMOVING;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.binlogOrderKey;
import static org.springframework.util.StringUtils.hasText;

/** Maintains the latest Windows profile delivery status and reports changes for incident handling. */
@Service
@RequiredArgsConstructor
public class WindowsProfileStatusProjector {

    private final WindowsProfileDeviceStatusRepository repository;
    private final ApplicationEventPublisher events;
    private final WindowsProfileStatusProjectionMapper mapper;

    public void project(WindowsProfileStatusUpdate update, String machineId) {
        repository.findForProjection(update.projectionId(), update.getTenantId())
                .ifPresentOrElse(stored -> updateProjection(update, machineId, stored),
                        () -> createProjection(update, machineId));
    }

    public void attachMachine(String tenantId, String statusId, String machineId) {
        if (!hasText(machineId)) {
            return;
        }
        repository.findForProjection(statusId, tenantId)
                .filter(stored -> stored.getMachineId() == null)
                .ifPresent(stored -> saveMachineLink(stored, machineId));
    }

    private void updateProjection(WindowsProfileStatusUpdate update, String machineId,
                                  WindowsProfileDeviceStatus stored) {
        int precedence = comparePrecedence(update, stored);
        if (precedence < 0) {
            return;
        }
        if (precedence == 0) {
            replayProjection(update, machineId, stored);
            return;
        }
        mapper.updateProjectionMetadata(update, resolveMachineLink(update, machineId, stored), stored);
        saveProjection(update, stored);
    }

    private void replayProjection(WindowsProfileStatusUpdate update, String machineId,
                                  WindowsProfileDeviceStatus stored) {
        String currentMachineId = resolveMachineLink(update, machineId, stored);
        if (Objects.equals(currentMachineId, stored.getMachineId())) {
            publishChange(stored);
            return;
        }
        stored.setMachineId(currentMachineId);
        if (isFirstUnlinkedFailureReplay(update, stored)) {
            stored.setUnlinkedFailureAt(stored.getUpdatedAt());
        }
        publishChange(repository.save(stored));
    }

    private static String resolveMachineLink(WindowsProfileStatusUpdate update, String machineId,
                                             WindowsProfileDeviceStatus stored) {
        if (hasText(machineId)) {
            return machineId;
        }
        return update.getKind() == INSTALL ? null : stored.getMachineId();
    }

    private static boolean isFirstUnlinkedFailureReplay(WindowsProfileStatusUpdate update,
                                                         WindowsProfileDeviceStatus stored) {
        return update.getStatus() == FAILED && isLiveFailureWithoutMachine(update, stored)
                && update.getSourcePosition().equals(stored.getFailureCycleId());
    }

    private void createProjection(WindowsProfileStatusUpdate update, String machineId) {
        WindowsProfileDeviceStatus row = mapper.toNewProjection(update, machineId);
        saveProjection(update, row);
    }

    private void saveMachineLink(WindowsProfileDeviceStatus stored, String machineId) {
        stored.setMachineId(machineId);
        publishChange(repository.save(stored));
    }

    private void saveProjection(WindowsProfileStatusUpdate update, WindowsProfileDeviceStatus row) {
        applyStatus(update, row);
        publishChange(repository.save(row));
    }

    private static void applyStatus(WindowsProfileStatusUpdate update, WindowsProfileDeviceStatus row) {
        if (update.getKind() == REMOVING) {
            return;
        }
        boolean removed = update.getKind() == REMOVED;
        WindowsProfileStatus status = update.getStatus();
        row.setRemoved(removed);
        row.setStatus(status);
        row.setDetail(failureDetail(update));
        if (removed || status == VERIFIED) {
            row.setFailureCycleId(null);
            row.setUnlinkedFailureAt(null);
        } else {
            trackNewFailure(update, row);
        }
    }

    private static void trackNewFailure(WindowsProfileStatusUpdate update, WindowsProfileDeviceStatus row) {
        boolean startsFailureCycle = update.getStatus() == FAILED && row.getFailureCycleId() == null;
        if (startsFailureCycle) {
            row.setFailureCycleId(update.getSourcePosition());
            if (isLiveFailureWithoutMachine(update, row)) {
                row.setUnlinkedFailureAt(update.getOccurredAt());
            }
        }
    }

    private static boolean isLiveFailureWithoutMachine(WindowsProfileStatusUpdate update, WindowsProfileDeviceStatus row) {
        return !update.isSnapshot() && row.getMachineId() == null;
    }

    private static String failureDetail(WindowsProfileStatusUpdate update) {
        return update.getStatus() == FAILED ? update.getDetail() : null;
    }

    private void publishChange(WindowsProfileDeviceStatus saved) {
        boolean hasDeliveryOutcome = saved.getStatus() != null || saved.isRemoved();
        if (saved.getMachineId() == null || !hasDeliveryOutcome) {
            return;
        }
        events.publishEvent(new WindowsProfileStatusChanged(saved, saved.getUpdatedAt()));
        boolean reportedUnlinkedFailure = saved.getStatus() == FAILED && saved.getUnlinkedFailureAt() != null;
        if (reportedUnlinkedFailure) {
            saved.setUnlinkedFailureAt(null);
            repository.save(saved);
        }
    }

    private static int comparePrecedence(WindowsProfileStatusUpdate update, WindowsProfileDeviceStatus stored) {
        String incomingOffset = binlogOrderKey(update.getSourcePosition());
        String storedOffset = binlogOrderKey(stored.getSourcePosition());
        boolean incomingBootstrap = update.isSnapshot() && incomingOffset == null;
        boolean storedBootstrap = stored.isSnapshot() && storedOffset == null;
        boolean hasBootstrap = incomingBootstrap || storedBootstrap;
        if (hasBootstrap) {
            return Boolean.compare(storedBootstrap, incomingBootstrap);
        }
        int order = incomingOffset != null && storedOffset != null
                ? incomingOffset.compareTo(storedOffset)
                : update.getSourcePosition().compareTo(stored.getSourcePosition());
        return order != 0 ? order : Boolean.compare(stored.isSnapshot(), update.isSnapshot());
    }
}
