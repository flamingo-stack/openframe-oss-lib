package com.openframe.data.nats.osupdate;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class OsUpdateInstallDispatch {

    String requestId;
    // The devices a delivery route carried the command to: 0 = none.
    int deviceCount;
    Instant createdAt;
}
