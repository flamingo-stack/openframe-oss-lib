package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.Optional;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.Kind.INSTALL;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.Kind.REMOVED;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.Kind.REMOVING;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.binlogOrderKey;

/** Maintains the latest Windows profile delivery status and reports changes for incident handling. */
@Service
@RequiredArgsConstructor
public class WindowsProfileStatusProjector {

    private final WindowsProfileDeviceStatusRepository repository;
    private final ApplicationEventPublisher events;
    private final WindowsProfileStatusProjectionMapper mapper;

    public void project(WindowsProfileStatusUpdate update, String machineId) {
        Optional<WindowsProfileDeviceStatus> stored = repository.findForProjection(update.projectionId(), update.getTenantId());
        if (stored.isPresent()) {
            updateProjection(update, machineId, stored.get());
        } else {
            createProjection(update, machineId);
        }
    }

    private void updateProjection(WindowsProfileStatusUpdate update, String machineId,
                                  WindowsProfileDeviceStatus stored) {
        if (isReplay(update, stored)) {
            publishChange(stored);
            return;
        }
        if (isOlder(update, stored) || update.getKind() == INSTALL && machineId == null) {
            return;
        }
        mapper.updateProjectionMetadata(update, machineId, stored);
        saveProjection(update, stored);
    }

    private void createProjection(WindowsProfileStatusUpdate update, String machineId) {
        if (update.getKind() != REMOVED && machineId == null) {
            return;
        }
        WindowsProfileDeviceStatus row = mapper.toNewProjection(update, machineId);
        row.setRemoved(update.getKind() != INSTALL);
        saveProjection(update, row);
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
        } else if (status == FAILED && row.getFailureCycleId() == null) {
            row.setFailureCycleId(update.getSourcePosition());
        }
    }

    private static String failureDetail(WindowsProfileStatusUpdate update) {
        return update.getStatus() == FAILED ? update.getDetail() : null;
    }

    private void publishChange(WindowsProfileDeviceStatus saved) {
        if (saved.getMachineId() != null) {
            events.publishEvent(new WindowsProfileStatusChanged(saved, saved.getUpdatedAt()));
        }
    }

    private static boolean isReplay(WindowsProfileStatusUpdate update, WindowsProfileDeviceStatus stored) {
        return stored.getSourcePosition().equals(update.getSourcePosition());
    }

    private static boolean isOlder(WindowsProfileStatusUpdate update, WindowsProfileDeviceStatus stored) {
        return update.isSnapshot() || !stored.isSnapshot()
                && compareSourcePositions(stored.getSourcePosition(), update.getSourcePosition()) > 0;
    }

    private static int compareSourcePositions(String storedPosition, String incomingPosition) {
        String storedOffset = binlogOrderKey(storedPosition);
        String incomingOffset = binlogOrderKey(incomingPosition);
        if (storedOffset != null && incomingOffset != null) {
            return storedOffset.compareTo(incomingOffset);
        }
        return storedPosition.compareTo(incomingPosition);
    }
}
