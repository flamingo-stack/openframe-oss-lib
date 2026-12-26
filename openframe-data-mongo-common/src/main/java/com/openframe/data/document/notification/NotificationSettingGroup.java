package com.openframe.data.document.notification;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** The "Notify about" checkboxes; membership is the descriptor's call and several types can share one group. */
@Getter
@AllArgsConstructor
public enum NotificationSettingGroup {
    TICKET_ASSIGNED("Ticket assigned"),
    TICKET_CREATED("Ticket created"),
    TICKET_STATUS_CHANGED("Ticket status changed"),
    CUSTOMER_REPLIED("Customer replied"),
    ADMIN_REPLIED("Admin replied"),
    MINGO_MESSAGES("New messages from Mingo"),
    MINGO_MEMORY("Memory"),
    APPROVAL_TICKET("Approval required ticket"),
    APPROVAL_MINGO("Approval required Mingo"),
    INSIGHTS("Insights"),
    EMAIL_TO_TICKET("Email to ticket"),
    OS_UPDATE_INSTALL_FAILED("OS update install failed"),
    OS_UPDATE_UNSTABLE("Unstable after OS update"),
    DEVICE_LOCKED_OR_WIPED("Device locked or wiped");

    private final String label;
}
