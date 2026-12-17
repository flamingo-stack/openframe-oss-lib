package com.openframe.client.service.rmm;

import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.nats.rmm.model.MachinePackageManagersMessage;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.Map;

@Getter
@Builder
public class ReportedPackageManagers {

    private final Map<PackageManagerType, PackageManagerState> states;
    private final Map<String, MachinePackageManagersMessage.Details> details;
    private final Map<PackageManagerType, String> bootstrapExecutionIds;
    private final Instant reportedAt;
}
