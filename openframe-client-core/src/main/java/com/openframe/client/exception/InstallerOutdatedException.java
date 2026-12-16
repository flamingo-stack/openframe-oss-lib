package com.openframe.client.exception;

import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public class InstallerOutdatedException extends BaseException {

    public InstallerOutdatedException() {
        super(ErrorCode.INSTALLER_OUTDATED, HttpStatus.UPGRADE_REQUIRED, "This installer is out of date. Download a new one.");
    }
}
