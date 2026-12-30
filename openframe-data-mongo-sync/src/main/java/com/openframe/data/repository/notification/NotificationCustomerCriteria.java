package com.openframe.data.repository.notification;

import org.springframework.data.mongodb.core.query.Criteria;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The rows of {@code notification_read_states} a person limited to some customers still sees: those about no
 * customer (and those stored before rows named their customers), and those about at least one of their customers.
 */
public final class NotificationCustomerCriteria {

    /** The read-state field naming the customers a notification is about. */
    public static final String FIELD_ORGANIZATION_IDS = "organizationIds";

    private NotificationCustomerCriteria() {
    }

    /** Narrows {@code criteria} to the rows a person limited to {@code customers} sees. */
    public static Criteria narrow(Criteria criteria, Collection<String> customers) {
        // null in $in matches a missing or null field: a row about no customer, or one older than the field.
        List<String> anyOfOrNone = new ArrayList<>(customers);
        anyOfOrNone.add(null);
        return criteria.and(FIELD_ORGANIZATION_IDS).in(anyOfOrNone);
    }
}
