package com.openframe.audit;

import com.openframe.core.exception.ConflictException;

class AuditReasonException extends ConflictException implements HasAuditReason {

    AuditReasonException(String message) {
        super(message);
    }

    @Override
    public String auditReason() {
        return "CANNOT_JOIN";
    }
}
