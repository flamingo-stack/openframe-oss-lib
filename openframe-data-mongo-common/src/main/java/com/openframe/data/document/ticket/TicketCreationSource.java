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
    API
}
