package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventFacet;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventFilterOption;
import com.openframe.api.dto.audit.AuditEventFilters;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.pinot.model.AuditEventColumn;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventFacetServiceSignInsTest {

    private static final Instant NINETY_TWO_DAYS_AGO = Instant.parse("2026-08-31T10:00:00Z");
    private static final Instant A_YEAR_AGO = Instant.parse("2025-12-01T10:00:00Z");
    private static final List<String> SIGN_INS = List.of("auth.login");
    private static final AuditEventFilterCriteria CRITERIA = AuditEventFilterCriteria.builder()
            .actorTypes(List.of(AuditActorType.END_USER))
            .actions(SIGN_INS)
            .build();
    private static final AuditEventFilterCriteria CRITERIA_WITHOUT_ACTIONS = AuditEventFilterCriteria.builder()
            .actorTypes(List.of(AuditActorType.END_USER))
            .build();
    private static final AuditEventQueryFilter SIGN_INS_FILTER = AuditEventQueryFilter.builder()
            .tenantId("tenant-1")
            .actorTypes(List.of("END_USER"))
            .actions(SIGN_INS)
            .occurredFrom(A_YEAR_AGO)
            .signInsOnly(true)
            .build();
    private static final AuditEventQueryFilter EVERY_ACTION_FILTER = AuditEventQueryFilter.builder()
            .tenantId("tenant-1")
            .actorTypes(List.of("END_USER"))
            .occurredFrom(NINETY_TWO_DAYS_AGO)
            .build();

    @Mock private PinotAuditEventRepository auditEventRepository;
    @Mock private AuditEventQueryFilterFactory filterFactory;
    @Mock private OrganizationRepository organizationRepository;

    private AuditEventFacetService service;

    @BeforeEach
    void setUp() {
        service = new AuditEventFacetService(auditEventRepository, filterFactory, organizationRepository, Runnable::run);
        lenient().when(filterFactory.create(CRITERIA)).thenReturn(SIGN_INS_FILTER);
        lenient().when(filterFactory.create(CRITERIA_WITHOUT_ACTIONS)).thenReturn(EVERY_ACTION_FILTER);
    }

    @Test
    void getFilters_actionsWhileOnlySignInsAreChosen_countedOverEveryActionInTheAuditTable() {
        // setup
        Set<AuditEventFacet> actionsOnly = Set.of(AuditEventFacet.ACTIONS);
        when(auditEventRepository.countEventsBy(AuditEventColumn.ACTION, EVERY_ACTION_FILTER))
                .thenReturn(Map.of("ticket.update", 3));

        // execution
        AuditEventFilters filters = service.getFilters(CRITERIA, actionsOnly).join();

        // verifications
        assertThat(filters.getActions())
                .extracting(AuditEventFilterOption::getValue, AuditEventFilterOption::getCount)
                .containsExactly(tuple("ticket.update", 3));
        verifyNoMoreInteractions(auditEventRepository);
    }

    @Test
    void getFilters_anotherListWhileOnlySignInsAreChosen_countedInTheSignInsTable() {
        // setup
        Set<AuditEventFacet> outcomesOnly = Set.of(AuditEventFacet.OUTCOMES);
        when(auditEventRepository.countEventsBy(AuditEventColumn.OUTCOME, SIGN_INS_FILTER))
                .thenReturn(Map.of("REFUSED", 2));

        // execution
        AuditEventFilters filters = service.getFilters(CRITERIA, outcomesOnly).join();

        // verifications
        assertThat(filters.getOutcomes())
                .extracting(AuditEventFilterOption::getValue, AuditEventFilterOption::getCount)
                .containsExactly(tuple("REFUSED", 2));
        verifyNoMoreInteractions(auditEventRepository);
    }
}
