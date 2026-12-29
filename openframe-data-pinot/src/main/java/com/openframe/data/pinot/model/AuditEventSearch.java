package com.openframe.data.pinot.model;

import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class AuditEventSearch {
    String text;
    List<String> deviceIds;
    List<String> userIds;
    boolean withoutMessagesToAssistant;
}
