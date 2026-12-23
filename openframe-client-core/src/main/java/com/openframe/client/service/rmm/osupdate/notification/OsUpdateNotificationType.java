package com.openframe.client.service.rmm.osupdate.notification;

import com.openframe.notification.spec.NotificationType;

// WARNING: names are stored in Notification.type and shared with every other NotificationType of the tenant: a
// name must not repeat one of theirs.
public enum OsUpdateNotificationType implements NotificationType {

    OS_UPDATE_INSTALL_FAILED,
    OS_UPDATE_UNSTABLE
}
