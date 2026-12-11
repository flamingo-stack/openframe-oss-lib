package com.openframe.client.service.rmm.osupdate;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnMissingBean(value = OsUpdateInstallFailureNotifier.class,
        ignored = NoOpOsUpdateInstallFailureNotifier.class)
public class NoOpOsUpdateInstallFailureNotifier implements OsUpdateInstallFailureNotifier {

    @Override
    public void notifyFailure(OsUpdateInstallFailure osUpdateInstallFailure) {
        // Nothing to tell without a notification service.
    }
}
