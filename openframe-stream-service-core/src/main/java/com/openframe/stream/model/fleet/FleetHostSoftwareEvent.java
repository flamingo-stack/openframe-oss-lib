package com.openframe.stream.model.fleet;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class FleetHostSoftwareEvent {

    private final FleetRowOperation operation;
    private final String commit;
    private final FleetHostSoftwareRow before;
    private final FleetHostSoftwareRow after;

    public Long getHostId() {
        FleetHostSoftwareRow changedRow = operation == FleetRowOperation.DELETE ? before : after;
        return changedRow.getHostId();
    }

    public boolean hasSoftwareChanges() {
        return operation != FleetRowOperation.UPDATE || !after.equals(before);
    }
}
