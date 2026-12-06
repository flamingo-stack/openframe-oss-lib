package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateInstallInput {

    // Null = every device.
    private String machineId;

    // OsUpdate.id. Null = every update, the drivers left out.
    private String osUpdateId;

    // Only the devices of these organizations. Null or empty = every organization.
    private List<String> organizationIds;
}
