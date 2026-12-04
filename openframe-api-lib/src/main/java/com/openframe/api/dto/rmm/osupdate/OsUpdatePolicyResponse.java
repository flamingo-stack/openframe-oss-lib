package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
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
    private OsUpdateIncidentSettings incidentSettings;
    private List<String> machineIds;
    private int deviceCount;
    private Instant createdAt;
    private Instant updatedAt;
}
