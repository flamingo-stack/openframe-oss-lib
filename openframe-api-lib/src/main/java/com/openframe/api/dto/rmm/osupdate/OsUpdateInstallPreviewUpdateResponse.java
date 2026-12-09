package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

// One update an install request would send, with the devices it would be sent to.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateInstallPreviewUpdateResponse {

    private String identifier;

    // Null = the updates of the tenant do not have it.
    private OsUpdateResponse osUpdate;

    private int deviceCount;
}
