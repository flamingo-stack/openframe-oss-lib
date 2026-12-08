package com.openframe.api.dto.device;

import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MachinePackageManagerResponse {

    private PackageManagerType type;
    private PackageManagerState state;
    private boolean managed;
    private String version;
    private Instant versionChangedAt;
    private String bootstrapExecutionId;
}
