package com.openframe.audit;

class AuditReasonException extends IllegalStateException implements HasAuditReason {

    AuditReasonException(String message) {
        super(message);
    }

    @Override
    public String auditReason() {
        return "CANNOT_JOIN";
    }
}
