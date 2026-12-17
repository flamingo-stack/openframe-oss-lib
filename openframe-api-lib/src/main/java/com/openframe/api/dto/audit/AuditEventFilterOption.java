package com.openframe.api.dto.audit;

import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class AuditEventFilterOption {
    String value;
    String label;
    int count;
}
