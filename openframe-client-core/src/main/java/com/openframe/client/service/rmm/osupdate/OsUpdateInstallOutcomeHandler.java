package com.openframe.client.service.rmm.osupdate;

// Told FAILED once when an update fails twice on a device (a wrong clock of the device at once), RECOVERED once when
// it is installed after it failed, never at every report.
// WARNING: RECOVERED also comes after a single failure that was never told FAILED.
public interface OsUpdateInstallOutcomeHandler {

    void handle(OsUpdateInstallOutcome osUpdateInstallOutcome);
}
