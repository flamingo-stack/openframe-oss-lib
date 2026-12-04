package com.openframe.api.datafetcher;

import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventFilterInput;
import com.openframe.api.mapper.GraphQLAuditEventMapper;
import com.openframe.api.service.AuditEventQueryService;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.audit.AuditAction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventDataFetcherTest {

    private static final AuditEventFilterInput FILTER = new AuditEventFilterInput();

    @Mock private AuditEventQueryService auditEventQueryService;
    @Mock private GraphQLAuditEventMapper mapper;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @InjectMocks private AuditEventDataFetcher dataFetcher;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;

    static Stream<AuditEventFilterCriteria> listsOnOtherPages() {
        return Stream.of(
                AuditEventFilterCriteria.builder().deviceIds(List.of("device-1")).build(),
                AuditEventFilterCriteria.builder().targetIds(List.of("ticket-1")).build(),
                AuditEventFilterCriteria.builder().correlationId("correlation-1").build(),
                AuditEventFilterCriteria.builder().parentEventId("event-1").build());
    }

    @ParameterizedTest
    @MethodSource("listsOnOtherPages")
    void auditEvents_listOnAnotherPage_storesNoView(AuditEventFilterCriteria criteria) {
        list(criteria, null);

        verifyNoInteractions(auditedMethodRunner);
    }

    @Test
    void auditEvents_laterPage_storesNoView() {
        list(AuditEventFilterCriteria.builder().build(), "Y3Vyc29y");

        verifyNoInteractions(auditedMethodRunner);
    }

    static Stream<AuditEventFilterCriteria> wholeLogs() {
        return Stream.of(
                AuditEventFilterCriteria.builder().deviceIds(List.of("device-1", "device-2")).build(),
                AuditEventFilterCriteria.builder().targetIds(List.of("ticket-1", "ticket-2")).build(),
                AuditEventFilterCriteria.builder().correlationId(" ").parentEventId(" ").build());
    }

    @ParameterizedTest
    @MethodSource("wholeLogs")
    void auditEvents_listOfTheWholeLog_storesTheView(AuditEventFilterCriteria criteria) {
        list(criteria, null);

        assertThat(storedCall().action()).isEqualTo(AuditAction.AUDIT_LOG_VIEW);
    }

    @Test
    void auditEvents_blankPageMarker_storesTheViewAsAFirstPage() {
        list(AuditEventFilterCriteria.builder().build(), "");

        assertThat(storedCall().action()).isEqualTo(AuditAction.AUDIT_LOG_VIEW);
    }

    @Test
    void auditEvents_oneCustomersLog_storesTheViewUnderThatCustomer() {
        list(AuditEventFilterCriteria.builder().organizationIds(List.of("org-1")).build(), null);

        assertThat(storedCall().organizationIdOf().apply(null)).isEqualTo("org-1");
    }

    static Stream<AuditEventFilterCriteria> logsOfMoreThanOneCustomer() {
        return Stream.of(
                AuditEventFilterCriteria.builder().organizationIds(List.of("org-1", "org-2")).build(),
                AuditEventFilterCriteria.builder().organizationIds(List.of("org-1")).withoutOrganization(true).build());
    }

    @ParameterizedTest
    @MethodSource("logsOfMoreThanOneCustomer")
    void auditEvents_logOfMoreThanOneCustomer_storesTheViewUnderNone(AuditEventFilterCriteria criteria) {
        list(criteria, null);

        assertThat(storedCall().organizationIdOf().apply(null)).isNull();
    }

    @Test
    void auditEvents_switchesThatAreOff_storesNeither() {
        list(AuditEventFilterCriteria.builder().search(" ").build(), null);

        assertThat(storedCall().detailsFromResult().apply(null))
                .containsEntry("withoutOrganization", null)
                .containsEntry("topLevelOnly", null)
                .containsEntry("search", null);
    }

    @Test
    void auditEvents_switchesThatAreOn_storesThem() {
        list(AuditEventFilterCriteria.builder().withoutOrganization(true).topLevelOnly(true).search("x").build(), null);

        assertThat(storedCall().detailsFromResult().apply(null))
                .containsEntry("withoutOrganization", true)
                .containsEntry("topLevelOnly", true)
                .containsEntry("search", "x");
    }

    @Test
    void auditEvent_notFound_storesTheRefusalUnderNoCustomer() {
        dataFetcher.auditEvent("id-1");

        AuditCall call = storedCall();
        assertThat(call.organizationIdOf().apply(null)).isNull();
        assertThat(call.deviceIdOf().apply(null)).isNull();
        assertThat(call.detailsFromResult().apply(null)).isEmpty();
    }

    @Test
    void auditEvent_notFound_answersNothing() {
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenThrow(new NotFoundException("Audit event not found: event-1"));

        assertThat(dataFetcher.auditEvent("id-1")).isNull();
    }

    private void list(AuditEventFilterCriteria criteria, String after) {
        when(mapper.toFilterCriteria(FILTER, null)).thenReturn(criteria);
        dataFetcher.auditEvents(FILTER, null, 20, after);
    }

    private AuditCall storedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }
}
