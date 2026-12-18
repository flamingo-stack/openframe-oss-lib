package com.openframe.api.exception;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;

public class InstallerLinkNotFoundException extends NotFoundException {

    public InstallerLinkNotFoundException() {
        super(ErrorCode.INSTALLER_LINK_NOT_FOUND, "This installer link is no longer valid.");
    }
}
