package com.openframe.client.service.rmm.osupdate;

// Told once when an update on a device fails and once when it is installed after it failed, never at every report.
public interface OsUpdateInstallOutcomeHandler {

    void handle(OsUpdateInstallOutcome osUpdateInstallOutcome);
}
