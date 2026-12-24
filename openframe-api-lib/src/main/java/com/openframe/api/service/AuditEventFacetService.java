package com.openframe.api.service;

import com.openframe.security.access.CallerCustomers;
import com.openframe.security.access.SecurityContextExecutors;
import com.openframe.api.config.DeviceFilterExecutorConfig;
import com.openframe.api.dto.audit.AuditEventFacet;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventFilterOption;
import com.openframe.api.dto.audit.AuditEventFilters;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.pinot.model.AuditEventColumn;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static com.openframe.api.dto.audit.AuditEventFacet.ACTIONS;
import static com.openframe.api.dto.audit.AuditEventFacet.ACTOR_TYPES;
import static com.openframe.api.dto.audit.AuditEventFacet.FILTERED_COUNT;
import static com.openframe.api.dto.audit.AuditEventFacet.ORGANIZATIONS;
import static com.openframe.api.dto.audit.AuditEventFacet.OUTCOMES;
import static com.openframe.api.dto.audit.AuditEventFacet.TARGET_TYPES;
import static com.openframe.api.dto.audit.AuditEventFacet.WITHOUT_ORGANIZATION_COUNT;
import static com.openframe.data.pinot.model.AuditEventColumn.ACTION;
import static com.openframe.data.pinot.model.AuditEventColumn.ACTOR_TYPE;
import static com.openframe.data.pinot.model.AuditEventColumn.ORGANIZATION_ID;
import static com.openframe.data.pinot.model.AuditEventColumn.OUTCOME;
import static com.openframe.data.pinot.model.AuditEventColumn.TARGET_TYPE;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.supplyAsync;

@Service
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditEventFacetService {

    private final PinotAuditEventRepository auditEventRepository;
    private final AuditEventQueryFilterFactory filterFactory;
    private final OrganizationRepository organizationRepository;
    private final Executor facetExecutor;

    public AuditEventFacetService(PinotAuditEventRepository auditEventRepository,
                                  AuditEventQueryFilterFactory filterFactory,
                                  OrganizationRepository organizationRepository,
                                  @Qualifier(DeviceFilterExecutorConfig.DEVICE_FILTER_FACET_EXECUTOR)
                                  Executor facetExecutor) {
        this.auditEventRepository = auditEventRepository;
        this.filterFactory = filterFactory;
        this.organizationRepository = organizationRepository;
        this.facetExecutor = SecurityContextExecutors.propagating(facetExecutor);
    }

    public CompletableFuture<AuditEventFilters> getFilters(AuditEventFilterCriteria criteria,
                                                           Set<AuditEventFacet> facets) {
        AuditEventQueryFilter filter = filterFactory.create(criteria);
        AuditEventQueryFilter everyOrganization = AuditEventQueryFilterFactory.withinCallerCustomers(
                filter.toBuilder().organizationIds(null).withoutOrganization(false).build());
        AuditEventQueryFilter noOrganization = everyOrganization.toBuilder().withoutOrganization(true).build();
        CompletableFuture<Map<String, Integer>> actorTypes =
                counts(facets, ACTOR_TYPES, ACTOR_TYPE, filter.toBuilder().actorTypes(null).build());
        CompletableFuture<Map<String, Integer>> actions =
                counts(facets, ACTIONS, ACTION, everyAction(criteria, filter));
        CompletableFuture<Map<String, Integer>> outcomes =
                counts(facets, OUTCOMES, OUTCOME, filter.toBuilder().outcomes(null).build());
        CompletableFuture<Map<String, Integer>> targetTypes =
                counts(facets, TARGET_TYPES, TARGET_TYPE, filter.toBuilder().targetTypes(null).build());
        CompletableFuture<Map<String, Integer>> organizations =
                counts(facets, ORGANIZATIONS, ORGANIZATION_ID, everyOrganization);
        CompletableFuture<Integer> withoutOrganizationCount = query(facets, WITHOUT_ORGANIZATION_COUNT, 0,
                () -> CallerCustomers.restriction().isPresent() ? 0 : auditEventRepository.countEvents(noOrganization));
        CompletableFuture<Integer> filteredCount = query(facets, FILTERED_COUNT, 0,
                () -> auditEventRepository.countEvents(filter));
        return CompletableFuture.allOf(actorTypes, actions, outcomes, targetTypes, organizations,
                        withoutOrganizationCount, filteredCount)
                .thenApply(_ -> AuditEventFilters.builder()
                        .actorTypes(options(actorTypes.join(), AuditActorType::labelOf))
                        .actions(options(actions.join(), AuditAction::labelOf))
                        .outcomes(options(outcomes.join(), AuditOutcome::labelOf))
                        .targetTypes(options(targetTypes.join(), AuditTargetType::labelOf))
                        .organizations(organizationOptions(organizations.join()))
                        .withoutOrganizationCount(withoutOrganizationCount.join())
                        .filteredCount(filteredCount.join())
                        .build());
    }

    private AuditEventQueryFilter everyAction(AuditEventFilterCriteria criteria, AuditEventQueryFilter filter) {
        if (!filter.isSignInsOnly()) {
            return filter.toBuilder().actions(null).build();
        }
        AuditEventFilterCriteria withoutActions = criteria.toBuilder().actions(null).build();
        return filterFactory.create(withoutActions);
    }

    private CompletableFuture<Map<String, Integer>> counts(Set<AuditEventFacet> facets, AuditEventFacet facet,
                                                           AuditEventColumn column, AuditEventQueryFilter filter) {
        return query(facets, facet, Map.of(), () -> auditEventRepository.countEventsBy(column, filter));
    }

    private <T> CompletableFuture<T> query(Set<AuditEventFacet> facets, AuditEventFacet facet, T notRequested,
                                           Supplier<T> query) {
        return facets.contains(facet) ? supplyAsync(query, facetExecutor) : completedFuture(notRequested);
    }

    private static List<AuditEventFilterOption> options(Map<String, Integer> counts, UnaryOperator<String> labelOf) {
        Map<String, String> labels = counts.keySet().stream()
                .collect(Collectors.toMap(Function.identity(), labelOf));
        return options(counts, labels);
    }

    private List<AuditEventFilterOption> organizationOptions(Map<String, Integer> counts) {
        if (counts.isEmpty()) {
            return List.of();
        }
        Map<String, String> names = organizationRepository.findByOrganizationIdIn(counts.keySet()).stream()
                .collect(Collectors.toMap(Organization::getOrganizationId, Organization::getName));
        return options(counts, names);
    }

    private static List<AuditEventFilterOption> options(Map<String, Integer> counts, Map<String, String> labels) {
        return counts.entrySet().stream()
                .map(option -> AuditEventFilterOption.builder()
                        .value(option.getKey())
                        .label(labels.getOrDefault(option.getKey(), option.getKey()))
                        .count(option.getValue())
                        .build())
                .toList();
    }
}
