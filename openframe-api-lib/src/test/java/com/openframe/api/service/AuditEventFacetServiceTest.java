package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventFacet;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventFilterOption;
import com.openframe.api.dto.audit.AuditEventFilters;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.pinot.model.AuditEventCountColumn;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static com.openframe.api.dto.audit.AuditEventFacet.ACTIONS;
import static com.openframe.api.dto.audit.AuditEventFacet.ACTOR_TYPES;
import static com.openframe.api.dto.audit.AuditEventFacet.ORGANIZATIONS;
import static com.openframe.api.dto.audit.AuditEventFacet.OUTCOMES;
import static com.openframe.api.dto.audit.AuditEventFacet.TARGET_TYPES;
import static com.openframe.api.dto.audit.AuditEventFacet.WITHOUT_ORGANIZATION_COUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventFacetServiceTest {

    private static final AuditEventFilterCriteria CRITERIA = AuditEventFilterCriteria.builder().build();
    private static final AuditEventQueryFilter EVERY_FILTER = AuditEventQueryFilter.builder()
            .tenantId("tenant-1")
            .actorTypes(List.of("USER"))
            .actions(List.of("ticket.update"))
            .outcomes(List.of("REFUSED"))
            .targetTypes(List.of("TICKET"))
            .organizationIds(List.of("org-1"))
            .withoutOrganization(true)
            .build();

    @Mock private PinotAuditEventRepository auditEventRepository;
    @Mock private AuditEventQueryFilterFactory filterFactory;
    @Mock private OrganizationRepository organizationRepository;
    private AuditEventFacetService service;

    @BeforeEach
    void setUp() {
        service = new AuditEventFacetService(auditEventRepository, filterFactory, organizationRepository, Runnable::run);
    }

    static Stream<Arguments> facets() {
        return Stream.of(
                Arguments.of(ACTOR_TYPES, AuditEventCountColumn.ACTOR_TYPE, EVERY_FILTER.toBuilder().actorTypes(null).build()),
                Arguments.of(ACTIONS, AuditEventCountColumn.ACTION, EVERY_FILTER.toBuilder().actions(null).build()),
                Arguments.of(OUTCOMES, AuditEventCountColumn.OUTCOME, EVERY_FILTER.toBuilder().outcomes(null).build()),
                Arguments.of(TARGET_TYPES, AuditEventCountColumn.TARGET_TYPE, EVERY_FILTER.toBuilder().targetTypes(null).build()),
                Arguments.of(ORGANIZATIONS, AuditEventCountColumn.ORGANIZATION_ID,
                        EVERY_FILTER.toBuilder().organizationIds(null).withoutOrganization(false).build()));
    }

    @ParameterizedTest
    @MethodSource("facets")
    void getFilters_oneListAsked_countsOnlyItAndWithoutItsOwnFilter(AuditEventFacet facet, AuditEventCountColumn column,
                                                                      AuditEventQueryFilter withoutItsOwn) {
        filters(facet);

        verify(auditEventRepository).countEventsBy(column, withoutItsOwn);
        verifyNoMoreInteractions(auditEventRepository);
    }

    @Test
    void getFilters_eventsOfNoCustomer_areCountedWithoutTheChosenCustomers() {
        AuditEventQueryFilter noCustomer = EVERY_FILTER.toBuilder().organizationIds(null).build();
        when(auditEventRepository.countEvents(noCustomer)).thenReturn(7);

        assertThat(filters(WITHOUT_ORGANIZATION_COUNT).getWithoutOrganizationCount()).isEqualTo(7);
    }

    @Test
    void getFilters_customers_areLabelledByNameOrByIdWhenDeleted() {
        AuditEventQueryFilter everyCustomer =
                EVERY_FILTER.toBuilder().organizationIds(null).withoutOrganization(false).build();
        when(auditEventRepository.countEventsBy(AuditEventCountColumn.ORGANIZATION_ID, everyCustomer))
                .thenReturn(Map.of("org-1", 2, "org-gone", 3));
        when(organizationRepository.findByOrganizationIdIn(Set.of("org-1", "org-gone")))
                .thenReturn(List.of(Organization.builder().organizationId("org-1").name("Acme").build()));

        assertThat(filters(ORGANIZATIONS).getOrganizations())
                .extracting(AuditEventFilterOption::getValue, AuditEventFilterOption::getLabel, AuditEventFilterOption::getCount)
                .containsExactlyInAnyOrder(tuple("org-1", "Acme", 2), tuple("org-gone", "org-gone", 3));
    }

    private AuditEventFilters filters(AuditEventFacet facet) {
        when(filterFactory.create(CRITERIA)).thenReturn(EVERY_FILTER);
        return service.getFilters(CRITERIA, Set.of(facet)).join();
    }
}
