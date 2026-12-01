package com.openframe.authz.exception;

import com.openframe.audit.HasAuditReason;
import com.openframe.authz.security.AuthAudit;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;

public class OwnerCannotSwitchTenantException extends ConflictException implements HasAuditReason {
    public OwnerCannotSwitchTenantException(String email) {
        super(ErrorCode.OWNER_CANNOT_SWITCH_TENANT, "Tenant owner cannot switch tenant: " + email);
    }

    @Override
    public String auditReason() {
        return AuthAudit.CANNOT_JOIN;
    }
}
