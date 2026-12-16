package com.openframe.notification.service;

import org.springframework.transaction.event.TransactionalEventListenerFactory;

import java.lang.reflect.Method;

/** Registers commit listeners for notifications written through programmatic transactions. */
class NotificationTransactionEventListenerFactory extends TransactionalEventListenerFactory {

    @Override
    public boolean supportsMethod(Method method) {
        return method.getDeclaringClass() == NotificationBroadcaster.class && super.supportsMethod(method);
    }
}
