package com.openframe.data.repository.notification;

import com.openframe.data.document.notification.NotificationReadState;

import java.util.List;

public interface CustomNotificationReadStateRepository {

    void bulkInsertUnordered(List<NotificationReadState> rows);

    /** Returns the rows inserted by this batch, excluding rows won by another writer. */
    List<NotificationReadState> insertNewRows(List<NotificationReadState> rows);
}
