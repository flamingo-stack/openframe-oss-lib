package com.openframe.data.document.ticket;

/**
 * How the ticket was created.
 * Auto-populated by system based on creation flow.
 */
public enum TicketCreationSource {
    FAE_FORM,
    FAE_DIALOG,
    ADMIN_DASHBOARD,
    EMAIL,
    MDM_PROFILE,
    INCIDENT,
    API;

    /** Created by a technician (dashboard or their integration), not by the end user. */
    public boolean isTechnicianCreated() {
        return this == ADMIN_DASHBOARD || this == API;
    }
}
