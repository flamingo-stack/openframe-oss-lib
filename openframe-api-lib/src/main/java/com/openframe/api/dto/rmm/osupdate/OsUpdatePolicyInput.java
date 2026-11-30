package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyInput {

    private String name;
    private boolean enabled;
    private Long restartDeadlineSeconds;
    private Integer restartCountdownSeconds;
    private OsUpdateInstallWindow installWindow;
    private int daysAfterRelease;
    private boolean securityOnly;
    private OsUpdateIncidentSettings incidentSettings;
    private List<String> machineIds;
}
