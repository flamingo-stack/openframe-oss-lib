package com.openframe.api.exception;

import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public class InstallerLinkEmailUnavailableException extends BaseException {

    private static final String MESSAGE = "The email could not be sent. Copy the link instead.";

    public InstallerLinkEmailUnavailableException() {
        super(ErrorCode.INSTALLER_LINK_EMAIL_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, MESSAGE);
    }

    public InstallerLinkEmailUnavailableException(Throwable cause) {
        super(ErrorCode.INSTALLER_LINK_EMAIL_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, MESSAGE, cause);
    }
}
