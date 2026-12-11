package com.openframe.data.integration.support;

import com.openframe.data.document.notification.Notification;

import java.time.Instant;

public final class NotificationFixtures {

    public static final String TENANT_ID = "notification-test-tenant";

    private NotificationFixtures() {
    }

    public static Notification basic() {
        return basic("welcome");
    }

    public static Notification basic(String type) {
        return Notification.builder()
                .tenantId(TENANT_ID)
                .title(type)
                .createdAt(Instant.now())
                .type(type)
                .build();
    }
}
