package com.openframe.client.service.rmm.osupdate;

public interface OsUpdateInstallFailureNotifier {

    void notifyFailure(OsUpdateInstallFailure osUpdateInstallFailure);
}
