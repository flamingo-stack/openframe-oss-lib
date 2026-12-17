package com.openframe.data.document.device;

import java.time.Instant;

public interface MdmRequest {

    String getRequestId();

    Instant getRequestedAt();

    String getRequestedBy();
}
