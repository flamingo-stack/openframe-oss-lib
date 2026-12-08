package com.openframe.data.document.device;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class MachinePackageManagerDetails {
    private Boolean supported;
    private String version;
    private Instant versionChangedAt;
    private String bootstrapExecutionId;
}
