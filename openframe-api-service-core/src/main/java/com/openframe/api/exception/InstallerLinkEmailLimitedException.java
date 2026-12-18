package com.openframe.api.exception;

import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public class InstallerLinkEmailLimitedException extends BaseException {

    public InstallerLinkEmailLimitedException() {
        super(ErrorCode.INSTALLER_LINK_EMAIL_LIMITED, HttpStatus.TOO_MANY_REQUESTS,
                "Too many installer emails today. Copy the link instead.");
    }
}
