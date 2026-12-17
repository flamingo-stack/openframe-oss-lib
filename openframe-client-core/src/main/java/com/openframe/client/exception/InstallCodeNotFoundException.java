package com.openframe.client.exception;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;

public class InstallCodeNotFoundException extends NotFoundException {

    public InstallCodeNotFoundException() {
        super(ErrorCode.INSTALL_CODE_NOT_FOUND, "Install code not found");
    }
}
