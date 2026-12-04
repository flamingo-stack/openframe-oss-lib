package com.openframe.audit;

import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditRequestInfo;
import lombok.With;

import static org.apache.commons.lang3.ObjectUtils.firstNonNull;

public record AuditContext(@With AuditActor actor, AuditRequestInfo requestInfo, String parentEventId,
                           String rootEventId) {

    public AuditContext(AuditActor actor, AuditRequestInfo requestInfo, String parentEventId) {
        this(actor, requestInfo, parentEventId, parentEventId);
    }

    public AuditContext under(String eventId) {
        return under(eventId, rootEventId);
    }

    public AuditContext under(String eventId, String rootOfEvent) {
        return new AuditContext(actor, requestInfo, eventId, firstNonNull(rootOfEvent, eventId));
    }

    public AuditContext withoutParent() {
        return new AuditContext(actor, requestInfo, null);
    }
}
