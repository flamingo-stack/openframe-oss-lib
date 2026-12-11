package com.openframe.api.exception;

import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public class InstallerFileUnavailableException extends BaseException {

    private static final String MESSAGE = "The installer file is not available right now. Try again later.";

    public InstallerFileUnavailableException() {
        super(ErrorCode.INSTALLER_FILE_UNAVAILABLE, HttpStatus.BAD_GATEWAY, MESSAGE);
    }

    public InstallerFileUnavailableException(Throwable cause) {
        super(ErrorCode.INSTALLER_FILE_UNAVAILABLE, HttpStatus.BAD_GATEWAY, MESSAGE, cause);
    }
}
