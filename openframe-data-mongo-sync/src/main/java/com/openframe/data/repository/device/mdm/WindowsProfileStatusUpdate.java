package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import lombok.Value;

import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Identifies a Windows profile delivery change for a PC in a workspace. */
@Value
public class WindowsProfileStatusUpdate {

    private static final Pattern BINLOG_POSITION =
            Pattern.compile("[0-9]{19}:([0-9]{19}:[0-9]{19}:[0-9]{10})");

    private final String tenantId;
    private final String profileUuid;
    private final String profileName;
    private final long fleetHostId;
    private final String sourcePosition;
    private final Instant occurredAt;
    private final boolean snapshot;
    private final Kind kind;
    private final WindowsProfileStatus status;
    private final String detail;

    public enum Kind {
        INSTALL,
        REMOVING,
        REMOVED
    }

    public static String binlogOrderKey(String position) {
        if (position == null) {
            return null;
        }
        Matcher match = BINLOG_POSITION.matcher(position);
        return match.matches() ? match.group(1) : null;
    }

    public String projectionId() {
        return tenantId + ":" + profileUuid + ":" + fleetHostId;
    }
}
