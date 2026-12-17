package com.openframe.data.document.ticket;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class TicketCreationSourceTest {

    @ParameterizedTest
    @EnumSource(value = TicketCreationSource.class, names = {"ADMIN_DASHBOARD", "API"})
    void isTechnicianCreated_dashboardOrApi_true(TicketCreationSource source) {
        assertThat(source.isTechnicianCreated()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = TicketCreationSource.class, names = {"FAE_FORM", "FAE_DIALOG", "EMAIL"})
    void isTechnicianCreated_clientSources_false(TicketCreationSource source) {
        assertThat(source.isTechnicianCreated()).isFalse();
    }
}
