package com.openframe.api.exception;

import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public class InstallerLinkRateLimitedException extends BaseException {

    public InstallerLinkRateLimitedException() {
        super(ErrorCode.INSTALLER_RATE_LIMITED, HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again later.");
    }
}
