package com.openframe.api.service;

import com.openframe.api.dto.timetracking.CreateTimeEntryCommand;
import com.openframe.api.dto.timetracking.UpdateTimeEntryCommand;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class TimeEntryServiceAuditTest {

    private static final Instant STARTED_AT = Instant.parse("2026-11-20T09:00:00Z");
    private static final Map<String, Object> ASKED_VALUES = Map.of("userId", "employee-1",
            "ticketIds", List.of("ticket-1"), "organizationId", "org-1", "durationSeconds", 7200L,
            "startedAt", STARTED_AT);
    private static final TimeEntry SAVED_ENTRY = TimeEntry.builder().id("entry-1").build();
    private static final String EDITOR_ID = "admin-1";

    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks private TimeEntryService timeEntryService;

    @Test
    void createTimeEntry_refused_filesTheEventUnderTheAskedCustomer() {
        // execution
        audited().createTimeEntry(EDITOR_ID, createTimeEntryCommand());

        // verifications
        assertThat(capturedCall().organizationIdOf().apply(null)).isEqualTo("org-1");
    }

    @Test
    void createTimeEntry_created_doesNotFileTheEventUnderTheAskedCustomer() {
        // execution
        audited().createTimeEntry(EDITOR_ID, createTimeEntryCommand());

        // verifications
        assertThat(capturedCall().organizationIdOf().apply(SAVED_ENTRY)).isNull();
    }

    @Test
    void updateTimeEntry_refused_keepsTheAskedOwnerTicketCustomerDurationAndStart() {
        // execution
        audited().updateTimeEntry(EDITOR_ID, updateTimeEntryCommand("ticket-1", "org-1"));

        // verifications
        assertThat(capturedCall().detailsOf().apply(null))
                .containsAllEntriesOf(ASKED_VALUES)
                .containsEntry("sentEmpty", null)
                .hasSize(6);
    }

    @Test
    void updateTimeEntry_refusedTicketAndCustomerRemoval_saysThatBothWereSentEmpty() {
        // execution
        audited().updateTimeEntry(EDITOR_ID, updateTimeEntryCommand("", ""));

        // verifications
        assertThat(capturedCall().detailsOf().apply(null))
                .containsEntry("ticketIds", null)
                .containsEntry("sentEmpty", List.of("ticketIds"))
                .containsEntry("organizationId", "");
    }

    @Test
    void updateTimeEntry_refusedWithoutATicketOrCustomer_saysNothingAboutThem() {
        // execution
        audited().updateTimeEntry(EDITOR_ID, updateTimeEntryCommand(null, null));

        // verifications
        assertThat(capturedCall().detailsOf().apply(null))
                .containsEntry("ticketIds", null)
                .containsEntry("sentEmpty", null)
                .containsEntry("organizationId", null);
    }

    @Test
    void updateTimeEntry_saved_storesNoDetails() {
        // execution
        audited().updateTimeEntry(EDITOR_ID, updateTimeEntryCommand("ticket-1", "org-1"));

        // verifications
        assertThat(capturedCall().detailsOf().apply(SAVED_ENTRY)).isEmpty();
    }

    @Test
    void deleteTimeEntry_nothingDeleted_storesNoEvent() {
        // execution
        audited().deleteTimeEntry(EDITOR_ID, "entry-1");

        // verifications
        assertThat(capturedCall().storeIf().test(null)).isFalse();
    }

    private TimeEntryService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(timeEntryService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }

    private static CreateTimeEntryCommand createTimeEntryCommand() {
        return CreateTimeEntryCommand.builder().userId("employee-1").ticketId("ticket-1").organizationId("org-1")
                .startedAt(STARTED_AT).durationSeconds(7200).build();
    }

    private static UpdateTimeEntryCommand updateTimeEntryCommand(String ticketId, String organizationId) {
        return UpdateTimeEntryCommand.builder().id("entry-1").userId("employee-1").ticketId(ticketId)
                .organizationId(organizationId).startedAt(STARTED_AT).durationSeconds(7200L).build();
    }
}
