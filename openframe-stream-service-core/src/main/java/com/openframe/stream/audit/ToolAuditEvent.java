package com.openframe.stream.audit;

import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;

public record ToolAuditEvent(AuditEntry entry, AuditActor actor, String parentEventId, String rootEventId) {

    public ToolAuditEvent(AuditEntry entry, AuditActor actor) {
        this(entry, actor, null, null);
    }
}
