package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class OsUpdateFilterOption {

    String value;
    String label;
    Integer count;
}
