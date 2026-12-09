package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.List;

@Data
@Builder
public class OsUpdatePolicyResponse {
    private String id;
    private String name;
    private boolean enabled;
    private Long restartDeadlineSeconds;
    private Integer restartCountdownSeconds;
    private OsUpdateInstallWindow installWindow;
    private int daysAfterRelease;
    private OsUpdateIncidentSettings incidentSettings;
    private List<String> machineIds;
    private List<String> organizationIds;
    private OsProductType osProductType;
    private int deviceCount;
    private Instant createdAt;
    private Instant updatedAt;
}
