package com.openframe.authz.exception;

import com.openframe.audit.HasAuditReason;
import com.openframe.authz.security.AuthAudit;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;

public class UserActiveInAnotherTenantException extends ConflictException implements HasAuditReason {
    public UserActiveInAnotherTenantException(String email) {
        super(ErrorCode.USER_ACTIVE_IN_ANOTHER_TENANT, "User is active in another tenant: " + email);
    }

    @Override
    public String auditReason() {
        return AuthAudit.CANNOT_JOIN;
    }
}
