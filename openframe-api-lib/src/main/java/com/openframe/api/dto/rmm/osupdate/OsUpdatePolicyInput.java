package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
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
    private OsUpdateIncidentSettings incidentSettings;
    private List<String> machineIds;
    // Null = only machineIds.
    private OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices;
}
