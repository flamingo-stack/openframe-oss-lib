package com.openframe.api.exception;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;

/** No role with this id in the tenant. */
public class RoleNotFoundException extends NotFoundException {

    public RoleNotFoundException(String roleId) {
        super(ErrorCode.ROLE_NOT_FOUND, "Role not found: " + roleId);
    }
}
