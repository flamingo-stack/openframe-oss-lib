package com.openframe.data.pinot.model;

import java.util.Map;

public record AuditEventResultCounts(Map<String, Integer> outcomes, int sent) {
}
