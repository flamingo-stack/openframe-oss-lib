package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import lombok.Value;

import java.time.Instant;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.binlogOrderKey;

/** Reports a Windows profile delivery change for incident processing. */
@Value
public class WindowsProfileStatusChanged {

    private final WindowsProfileDeviceStatus current;
    private final Instant occurredAt;
    private final Instant failureOccurredAt;

    public WindowsProfileStatusChanged(WindowsProfileDeviceStatus current, Instant occurredAt) {
        this.current = current;
        this.occurredAt = occurredAt;
        this.failureOccurredAt = findFailureTime(current, occurredAt);
    }

    private static Instant findFailureTime(WindowsProfileDeviceStatus current, Instant occurredAt) {
        if (current.getStatus() != FAILED) {
            return null;
        }
        if (current.isSnapshot()) {
            return binlogOrderKey(current.getFailureCycleId()) == null ? null : current.getUnlinkedFailureAt();
        }
        if (current.getUnlinkedFailureAt() != null) {
            return current.getUnlinkedFailureAt();
        }
        return isFirstFailure(current) ? occurredAt : null;
    }

    private static boolean isFirstFailure(WindowsProfileDeviceStatus current) {
        return current.getSourcePosition() != null && current.getSourcePosition().equals(current.getFailureCycleId());
    }
}
