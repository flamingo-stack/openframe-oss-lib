package com.openframe.api.dto.rmm.osupdate;

public enum OsUpdateProblemCause {
    THIS_UPDATE,
    // The updates usually installed with it cannot be told apart from it.
    INSTALLED_TOGETHER
}
