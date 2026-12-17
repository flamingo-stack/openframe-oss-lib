package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

// Another update installed in the same go as this one, and on which share of this one's devices.
@Value
@Builder
public class OsUpdateInstalledTogether {

    String identifier;
    // Null = no record names it.
    String title;
    double share;
}
