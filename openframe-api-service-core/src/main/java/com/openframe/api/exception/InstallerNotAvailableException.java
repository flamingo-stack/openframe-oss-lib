package com.openframe.api.exception;

import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;

public class InstallerNotAvailableException extends ConflictException {

    public InstallerNotAvailableException() {
        super(ErrorCode.INSTALLER_NOT_AVAILABLE, "Installer files are not available for this account. Contact support.");
    }
}
