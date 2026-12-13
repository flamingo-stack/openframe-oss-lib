package com.openframe.api.datafetcher;

import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventFilterInput;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.mapper.GraphQLAuditEventMapper;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.AuditEventQueryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventDataFetcherTest {

    private static final AuditEventFilterInput FILTER = new AuditEventFilterInput();

    @Mock private AuditEventQueryService auditEventQueryService;
    @Mock private GraphQLAuditEventMapper mapper;
    @Mock private ApiServiceAudit apiServiceAudit;
    @InjectMocks private AuditEventDataFetcher dataFetcher;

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

        verifyNoInteractions(apiServiceAudit);
    }

    @Test
    void auditEvents_laterPage_storesNoView() {
        list(AuditEventFilterCriteria.builder().build(), "Y3Vyc29y");

        verifyNoInteractions(apiServiceAudit);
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

        verify(apiServiceAudit).viewAuditLog(eq(criteria), any());
    }

    @Test
    void auditEvents_blankPageMarker_storesTheViewAsAFirstPage() {
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().build();

        list(criteria, "");

        verify(apiServiceAudit).viewAuditLog(eq(criteria), any());
    }

    private void list(AuditEventFilterCriteria criteria, String after) {
        when(mapper.toFilterCriteria(FILTER, null)).thenReturn(criteria);
        dataFetcher.auditEvents(FILTER, null, SortDirection.DESC, 20, after);
    }
}
