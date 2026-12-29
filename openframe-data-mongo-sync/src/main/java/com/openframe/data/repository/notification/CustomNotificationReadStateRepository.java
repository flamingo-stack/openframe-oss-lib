package com.openframe.data.repository.notification;

import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.RecipientType;

import java.util.List;
import java.util.Set;

public interface CustomNotificationReadStateRepository {

    void bulkInsertUnordered(List<NotificationReadState> rows);

    /** Returns the rows inserted by this batch, excluding rows won by another writer. */
    List<NotificationReadState> insertNewRows(List<NotificationReadState> rows);

    /** Whether the recipient has an unread row about no customer or about one of {@code customers}. */
    boolean existsUnreadForCustomers(String recipientId, RecipientType recipientType, Set<String> customers);

    /** The recipient's unread rows per category, counting only those about no customer or one of {@code customers}. */
    List<CategoryCount> unreadCountsByCategoryForCustomers(String recipientId, RecipientType recipientType,
                                                          Set<String> customers);
}
