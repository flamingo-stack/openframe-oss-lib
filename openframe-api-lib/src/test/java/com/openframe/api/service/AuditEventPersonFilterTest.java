package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventFacet;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.mapper.AuditEventViewMapperImpl;
import com.openframe.audit.targets.AuditPersonIds;
import com.openframe.data.pinot.model.AuditEventColumn;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventPersonFilterTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final String TENANT_ID = "tenant-1";
    private static final String PERSON = "PERSON";
    private static final String DEVICE = "DEVICE";
    private static final String KEPT_ID = "profile-kept";
    private static final String REMOVED_ID = "profile-removed";
    private static final String MACHINE_ID = "machine-1";

    @Mock private MachineRepository machineRepository;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditClock clock;
    @Mock private AuditPersonIds personIds;
    @Mock private AuditSignInsTable auditSignInsTable;
    @Mock private PinotAuditEventRepository auditEventRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Captor private ArgumentCaptor<AuditEventQueryFilter> filterCaptor;

    private AuditEventQueryFilterFactory factory;

    @BeforeEach
    void setUp() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("personIds", personIds);
        factory = factoryWith(beans);
    }

    @Test
    void create_joinedPerson_everyIdOfThePersonIsSearched() {
        // setup
        stubCommon();
        when(personIds.everyIdOf(KEPT_ID)).thenReturn(List.of(KEPT_ID, REMOVED_ID));
        AuditEventFilterCriteria criteria = criteria(List.of(PERSON), List.of(KEPT_ID));

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter)
                .returns(List.of(PERSON), AuditEventQueryFilter::getTargetTypes)
                .returns(List.of(KEPT_ID, REMOVED_ID), AuditEventQueryFilter::getTargetIds);
    }

    @Test
    void create_bothIdsOfOnePerson_eachIdSearchedOnce() {
        // setup
        stubCommon();
        when(personIds.everyIdOf(KEPT_ID)).thenReturn(List.of(KEPT_ID, REMOVED_ID));
        when(personIds.everyIdOf(REMOVED_ID)).thenReturn(List.of(KEPT_ID, REMOVED_ID));
        AuditEventFilterCriteria criteria = criteria(List.of(PERSON), List.of(REMOVED_ID, KEPT_ID));

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.getTargetIds()).containsExactly(KEPT_ID, REMOVED_ID);
    }

    @Test
    void create_personAndDeviceTogether_deviceIdStaysInTheFilter() {
        // setup
        stubCommon();
        when(personIds.everyIdOf(KEPT_ID)).thenReturn(List.of(KEPT_ID, REMOVED_ID));
        when(personIds.everyIdOf(MACHINE_ID)).thenReturn(List.of());
        AuditEventFilterCriteria criteria = criteria(List.of(PERSON, DEVICE), List.of(KEPT_ID, MACHINE_ID));

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.getTargetIds()).containsExactlyInAnyOrder(KEPT_ID, REMOVED_ID, MACHINE_ID);
    }

    @Test
    void create_anotherTargetType_idsStayAsGiven() {
        // setup
        stubCommon();
        AuditEventFilterCriteria criteria = criteria(List.of(DEVICE), List.of("machine-1"));

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.getTargetIds()).containsExactly("machine-1");
        verifyNoInteractions(personIds);
    }

    @Test
    void create_noTargetType_idsStayAsGiven() {
        // setup
        stubCommon();
        AuditEventFilterCriteria criteria = criteria(null, List.of(KEPT_ID));

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.getTargetIds()).containsExactly(KEPT_ID);
        verifyNoInteractions(personIds);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void create_peopleWithoutIds_filterUnchanged(List<String> noIds) {
        // setup
        stubCommon();
        AuditEventFilterCriteria criteria = criteria(List.of(PERSON), noIds);

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.getTargetIds()).isEqualTo(noIds);
        verifyNoInteractions(personIds);
    }

    @Test
    void create_clientIdentityOff_idsStayAsGiven() {
        // setup
        stubCommon();
        AuditEventQueryFilterFactory withoutIdentity = factoryWith(new StaticListableBeanFactory());
        AuditEventFilterCriteria criteria = criteria(List.of(PERSON), List.of(KEPT_ID));

        // execution
        AuditEventQueryFilter filter = withoutIdentity.create(criteria);

        // verifications
        assertThat(filter.getTargetIds()).containsExactly(KEPT_ID);
    }

    @Test
    void getFilters_joinedPerson_actionsCountedOverEveryIdOfThePerson() {
        // setup
        stubCommon();
        when(personIds.everyIdOf(KEPT_ID)).thenReturn(List.of(KEPT_ID, REMOVED_ID));
        AuditEventFacetService facets = new AuditEventFacetService(auditEventRepository, factory,
                organizationRepository, Runnable::run);
        AuditEventFilterCriteria criteria = criteria(List.of(PERSON), List.of(KEPT_ID));

        // execution
        facets.getFilters(criteria, Set.of(AuditEventFacet.ACTIONS)).join();

        // verifications
        verify(auditEventRepository).countEventsBy(eq(AuditEventColumn.ACTION), filterCaptor.capture());
        assertThat(filterCaptor.getValue().getTargetIds()).containsExactly(KEPT_ID, REMOVED_ID);
    }

    private void stubCommon() {
        when(clock.now()).thenReturn(NOW);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
    }

    private AuditEventQueryFilterFactory factoryWith(StaticListableBeanFactory beans) {
        ObjectProvider<AuditPersonIds> provider = beans.getBeanProvider(AuditPersonIds.class);
        return new AuditEventQueryFilterFactory(machineRepository, tenantIdProvider, new AuditEventViewMapperImpl(),
                clock, provider, auditSignInsTable);
    }

    private static AuditEventFilterCriteria criteria(List<String> targetTypes, List<String> targetIds) {
        return AuditEventFilterCriteria.builder().targetTypes(targetTypes).targetIds(targetIds).build();
    }
}
