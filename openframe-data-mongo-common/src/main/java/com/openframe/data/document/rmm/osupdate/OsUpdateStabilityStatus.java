package com.openframe.data.document.rmm.osupdate;

public enum OsUpdateStabilityStatus {
    // Too little time on the device since the install to rate it: no score yet.
    COLLECTING,
    // Rated, and the score may still change.
    PRELIMINARY,
    // Rated for good.
    FINAL,
    // The window closed before there was enough time to rate the install.
    NOT_RATED
}
