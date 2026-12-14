package com.openframe.api.datafetcher;

import com.openframe.api.dto.timetracking.CreateTimeEntryCommand;
import com.openframe.api.dto.timetracking.CreateTimeEntryInput;
import com.openframe.api.dto.timetracking.UpdateTimeEntryCommand;
import com.openframe.api.dto.timetracking.UpdateTimeEntryInput;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.TimeEntryService;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

import static com.openframe.graphql.relay.NodeType.ORGANIZATION;
import static com.openframe.graphql.relay.NodeType.TICKET;
import static com.openframe.graphql.relay.NodeType.TIME_ENTRY;
import static com.openframe.graphql.relay.NodeType.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TimeEntryDataFetcherAuditTest {

    private static final RelayIdCodec CODEC = new RelayIdCodec();
    private static final Instant STARTED_AT = Instant.parse("2026-11-20T09:00:00Z");
    private static final String TICKET_CLEAR_SENTINEL = "VGlja2V0Og";

    @Mock private TimeEntryService timeEntryService;
    @Mock private ApiServiceAudit apiServiceAudit;
    @Captor private ArgumentCaptor<CreateTimeEntryCommand> createCaptor;
    @Captor private ArgumentCaptor<UpdateTimeEntryCommand> updateCaptor;
    @Captor private ArgumentCaptor<Supplier<Optional<TimeEntry>>> findCaptor;
    private TimeEntryDataFetcher dataFetcher;

    @BeforeEach
    void setUp() {
        dataFetcher = new TimeEntryDataFetcher(timeEntryService, CODEC, apiServiceAudit);
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").claim("sub", "user-1").build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.NO_AUTHORITIES));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createTimeEntry_refused_keepsTheAskedOwnerTicketDurationAndStart() {
        dataFetcher.createTimeEntry(createInput());

        verify(apiServiceAudit).createTimeEntry(createCaptor.capture(), any());
        assertThat(createCaptor.getValue()).isEqualTo(CreateTimeEntryCommand.builder()
                .userId("employee-1").ticketId("ticket-1").organizationId("org-1").startedAt(STARTED_AT)
                .durationSeconds(7200).build());
    }

    @Test
    void updateTimeEntry_refused_keepsTheAskedOwnerTicketDurationAndStart() {
        dataFetcher.updateTimeEntry(updateInput(CODEC.encode(TICKET, "ticket-1")));

        verify(apiServiceAudit).updateTimeEntry(updateCaptor.capture(), any());
        assertThat(updateCaptor.getValue()).isEqualTo(UpdateTimeEntryCommand.builder()
                .id("entry-1").userId("employee-1").ticketId("ticket-1").startedAt(STARTED_AT)
                .durationSeconds(7200L).build());
    }

    @Test
    void updateTimeEntry_refusedTicketRemoval_keepsNoTicketIds() {
        dataFetcher.updateTimeEntry(updateInput(TICKET_CLEAR_SENTINEL));

        verify(apiServiceAudit).updateTimeEntry(updateCaptor.capture(), any());
        assertThat(updateCaptor.getValue().getTicketId()).isEmpty();
    }

    @Test
    void deleteTimeEntry_entryOfAnotherTechnician_keepsItsOwnerTicketDurationAndStart() {
        TimeEntry entry = TimeEntry.builder()
                .id("entry-1").userId("employee-1").ticketId("ticket-1").durationSeconds(7200)
                .startedAt(STARTED_AT).build();
        when(timeEntryService.getTimeEntry("entry-1")).thenReturn(Optional.of(entry));

        dataFetcher.deleteTimeEntry(CODEC.encode(TIME_ENTRY, "entry-1"));

        verify(apiServiceAudit).deleteTimeEntry(eq("entry-1"), findCaptor.capture(), any());
        assertThat(findCaptor.getValue().get()).containsSame(entry);
    }

    private static CreateTimeEntryInput createInput() {
        return CreateTimeEntryInput.builder()
                .userId(CODEC.encode(USER, "employee-1"))
                .ticketId(CODEC.encode(TICKET, "ticket-1"))
                .organizationId(CODEC.encode(ORGANIZATION, "org-1"))
                .startedAt(STARTED_AT)
                .durationSeconds(7200)
                .build();
    }

    private static UpdateTimeEntryInput updateInput(String ticketId) {
        return UpdateTimeEntryInput.builder()
                .id(CODEC.encode(TIME_ENTRY, "entry-1"))
                .userId(CODEC.encode(USER, "employee-1"))
                .ticketId(ticketId)
                .startedAt(STARTED_AT)
                .durationSeconds(7200L)
                .build();
    }
}
