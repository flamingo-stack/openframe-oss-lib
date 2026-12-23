package com.openframe.stream.audit;

public record RemoteSessionAuditIds(String id, String startEventId, String startRootEventId, String technicianId) {
}
