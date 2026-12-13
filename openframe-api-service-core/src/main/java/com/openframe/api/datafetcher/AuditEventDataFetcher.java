package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dataloader.AuditEventChildCountDataLoader;
import com.openframe.api.dataloader.AuditEventHasFailuresDataLoader;
import com.openframe.api.dataloader.OrganizationDataLoader;
import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.dto.audit.AuditEventFacet;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventFilterInput;
import com.openframe.api.dto.audit.AuditEventFilters;
import com.openframe.api.dto.audit.AuditEventSummary;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.mapper.GraphQLAuditEventMapper;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.AuditEventFacetService;
import com.openframe.api.service.AuditEventQueryService;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

@DgsComponent
@Validated
@RequiredArgsConstructor
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditEventDataFetcher {

    private static final String AUDIT_EVENT = "AuditEvent";
    private static final String AUDIT_EVENT_DETAILS = "AuditEventDetails";
    private static final int MAX_SEARCH_LENGTH = 200;

    private final AuditEventQueryService auditEventQueryService;
    private final AuditEventFacetService auditEventFacetService;
    private final GraphQLAuditEventMapper mapper;
    private final ApiServiceAudit apiServiceAudit;

    @DgsQuery
    public GenericConnection<GenericEdge<AuditEventSummary>> auditEvents(
            @InputArgument @Valid AuditEventFilterInput filter,
            @InputArgument @Size(max = MAX_SEARCH_LENGTH) String search,
            @InputArgument SortDirection direction,
            @InputArgument @Min(1) Integer first,
            @InputArgument String after) {
        AuditEventFilterCriteria criteria = filterCriteria(filter, search);
        ConnectionArgs connectionArgs = ConnectionArgs.builder().first(first).after(after).build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.fromConnectionArgs(connectionArgs);
        GenericQueryResult<AuditEventSummary> result = pagination.hasCursor() || isPartOfAnotherPage(criteria)
                ? auditEventQueryService.findEvents(criteria, direction, pagination)
                : apiServiceAudit.viewAuditLog(criteria,
                        () -> auditEventQueryService.findEvents(criteria, direction, pagination));
        return mapper.toConnection(result);
    }

    @DgsQuery
    public AuditEventDetails auditEvent(@InputArgument @NotBlank String id) {
        return auditEventQueryService.openEvent(mapper.toEventId(id));
    }

    @DgsQuery
    public CompletableFuture<AuditEventFilters> auditEventFilters(@InputArgument @Valid AuditEventFilterInput filter,
                                                                  @InputArgument @Size(max = MAX_SEARCH_LENGTH) String search,
                                                                  DgsDataFetchingEnvironment dfe) {
        Set<AuditEventFacet> selected = Arrays.stream(AuditEventFacet.values())
                .filter(facet -> dfe.getSelectionSet().contains(facet.getGraphQlField()))
                .collect(Collectors.toSet());
        return auditEventFacetService.getFilters(filterCriteria(filter, search), selected);
    }

    @DgsData(parentType = AUDIT_EVENT, field = "childCount")
    @DgsData(parentType = AUDIT_EVENT_DETAILS, field = "childCount")
    public CompletableFuture<Integer> childCount(DgsDataFetchingEnvironment dfe) {
        AuditEventSummary event = dfe.getSource();
        DataLoader<String, Integer> dataLoader = dfe.getDataLoader(AuditEventChildCountDataLoader.NAME);
        return dataLoader.load(event.getEventId());
    }

    @DgsData(parentType = AUDIT_EVENT, field = "hasFailures")
    @DgsData(parentType = AUDIT_EVENT_DETAILS, field = "hasFailures")
    public CompletableFuture<Boolean> hasFailures(DgsDataFetchingEnvironment dfe) {
        AuditEventSummary event = dfe.getSource();
        DataLoader<String, Boolean> dataLoader = dfe.getDataLoader(AuditEventHasFailuresDataLoader.NAME);
        return dataLoader.load(event.getEventId());
    }

    @DgsData(parentType = AUDIT_EVENT, field = "organization")
    @DgsData(parentType = AUDIT_EVENT_DETAILS, field = "organization")
    public CompletableFuture<Organization> organization(DgsDataFetchingEnvironment dfe) {
        AuditEventSummary event = dfe.getSource();
        if (event.getOrganizationId() == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, Organization> dataLoader = dfe.getDataLoader(OrganizationDataLoader.NAME);
        return dataLoader.load(event.getOrganizationId());
    }

    @DgsData(parentType = AUDIT_EVENT, field = "device")
    @DgsData(parentType = AUDIT_EVENT_DETAILS, field = "device")
    public CompletableFuture<Machine> device(DgsDataFetchingEnvironment dfe) {
        AuditEventSummary event = dfe.getSource();
        if (event.getDeviceId() == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, Machine> dataLoader = dfe.getDataLoader("machineDataLoader");
        return dataLoader.load(event.getDeviceId());
    }

    private AuditEventFilterCriteria filterCriteria(AuditEventFilterInput filter, String search) {
        return mapper.toFilterCriteria(Objects.requireNonNullElseGet(filter, AuditEventFilterInput::new), search);
    }

    private static boolean isPartOfAnotherPage(AuditEventFilterCriteria criteria) {
        return isOneId(criteria.getDeviceIds()) || isOneId(criteria.getTargetIds())
                || hasText(criteria.getCorrelationId()) || hasText(criteria.getParentEventId())
                || hasText(criteria.getRootEventId());
    }

    private static boolean isOneId(List<String> ids) {
        return !isEmpty(ids) && ids.size() == 1;
    }
}
