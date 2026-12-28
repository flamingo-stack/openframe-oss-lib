package com.openframe.api.service;

import com.github.f4b6a3.ulid.Ulid;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.audit.AuditEventCursors;
import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventSummary;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.pinot.model.AuditEventCountColumn;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventResultCounts;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.api.service.AuditEventQueryFilterFactory.SEARCHABLE_PERIOD;
import static com.openframe.core.exception.ErrorCode.AUDIT_EVENT_ARCHIVED;
import static com.openframe.data.document.audit.AuditAction.DEVICE_RESULTS;
import static com.openframe.data.document.audit.AuditAction.ONE_EVENT_PER_DEVICE;
import static com.openframe.data.document.audit.AuditAction.OPENFRAME_UPDATES;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_ADOPT;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_INSTALL;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_UPDATE;

@Service
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditEventQueryService {

    /**
     * Parent events that can have events per device under them. Example: the OpenFrame agent is updated on 5 devices. That
     * is one DEVICE_CLIENT_UPDATE event, and under it 5 DEVICE_DELIVERY_RUN events, one per device.
     */
    private static final List<String> PARENTS_OF_DEVICE_EVENTS = Stream.of(OPENFRAME_UPDATES,
                    List.of(SOFTWARE_INSTALL.getName(), SOFTWARE_UPDATE.getName(), SOFTWARE_ADOPT.getName()))
            .flatMap(Collection::stream)
            .toList();

    private final PinotAuditEventRepository auditEventRepository;
    private final AuditEventQueryFilterFactory filterFactory;
    private final TenantIdProvider tenantIdProvider;
    private final AuditEventViewMapper mapper;

    public GenericQueryResult<AuditEventSummary> findEvents(AuditEventFilterCriteria criteria, SortDirection direction,
                                                            CursorPaginationCriteria pagination) {
        return findPage(filterFactory.create(criteria), direction, pagination, mapper::toSummary);
    }

    public GenericQueryResult<AuditEventDetails> findEventsWithDetails(AuditEventQueryFilter filter,
                                                                       SortDirection direction,
                                                                       CursorPaginationCriteria pagination) {
        AuditEventQueryFilter withDetails = filter.toBuilder().withDetails(true).withChanges(true).build();
        return findPage(withDetails, direction, pagination, mapper::toDetails);
    }

    private <T extends AuditEventSummary> GenericQueryResult<T> findPage(AuditEventQueryFilter filter,
                                                                         SortDirection direction,
                                                                         CursorPaginationCriteria paginationCriteria,
                                                                         Function<AuditEventProjection, T> toEvent) {
        CursorPaginationCriteria pagination = paginationCriteria.normalize();
        KeysetCursor position = AuditEventCursors.parse(pagination.getCursor());
        List<AuditEventProjection> fetched =
                auditEventRepository.findEvents(filter, direction.name(), position, pagination.getLimit() + 1);
        CursorPage<AuditEventProjection> page = CursorPage.assemble(fetched, pagination);
        List<T> events = page.items().stream().map(toEvent).toList();
        PageInfo pageInfo = PageInfo.builder()
                .hasNextPage(page.hasNextPage())
                .hasPreviousPage(page.hasPreviousPage())
                .startCursor(events.isEmpty() ? null : AuditEventCursors.encode(events.getFirst()))
                .endCursor(events.isEmpty() ? null : AuditEventCursors.encode(events.getLast()))
                .build();
        return GenericQueryResult.<T>builder().items(events).pageInfo(pageInfo).build();
    }

    public Optional<AuditEventSummary> findSummary(String eventId) {
        return findByIds(List.of(eventId)).map(mapper::toSummary).findFirst();
    }

    public AuditEventDetails openEvent(String eventId) {
        return findByIds(List.of(eventId))
                .map(mapper::toDetails)
                .findFirst()
                .orElseThrow(() -> archivedOrNotFound(eventId));
    }

    public Optional<AuditEventDetails> viewEvent(String eventId) {
        try {
            return Optional.of(openEvent(eventId));
        } catch (NotFoundException e) {
            log.debug("Audit event {} not found", eventId);
            return Optional.empty();
        }
    }

    public List<AuditEventDetails> findDetails(List<String> eventIds) {
        if (eventIds.isEmpty()) {
            return List.of();
        }
        return findByIds(eventIds).map(mapper::toDetails).toList();
    }

    /**
     * A technician may have access only to some customers, so the events of the other customers are removed from the
     * result.
     */
    private Stream<AuditEventProjection> findByIds(List<String> eventIds) {
        List<AuditEventProjection> events = auditEventRepository.findEventsByIds(tenantIdProvider.getTenantId(),
                eventIds, filterFactory.searchableFrom());
        return events.stream()
                .filter(event -> AuditEventQueryFilterFactory.isWithinCallerCustomers(event.getOrganizationId()));
    }

    private NotFoundException archivedOrNotFound(String eventId) {
        boolean archived = Ulid.isValid(eventId)
                && Ulid.from(eventId).getInstant().isBefore(filterFactory.searchableFrom());
        return archived
                ? new NotFoundException(AUDIT_EVENT_ARCHIVED, "Audit event is older than " + SEARCHABLE_PERIOD.toDays()
                        + " days and is in the archive: " + eventId)
                : new NotFoundException("Audit event not found: " + eventId);
    }

    /**
     * Counts what technicians did manually, without Mingo. Returns each technician with the number of their
     * events, the busiest first.
     */
    public Map<String, Integer> countByTechnician(AuditEventQueryFilter filter) {
        AuditEventQueryFilter doneByTechnicians =
                filter.toBuilder().actorTypes(List.of(AuditActorType.USER.name())).build();
        return auditEventRepository.countEventsBy(AuditEventCountColumn.ACTOR_NAME, doneByTechnicians);
    }

    /**
     * Counts how many different devices or records the events are about. For example, 5 events about 3 PCs give 3.
     * Null when some events don't say which PC they are about.
     */
    public Integer countDistinct(AuditEventCountColumn column, AuditEventQueryFilter filter, int totalEvents) {
        Map<String, Integer> eventCounts = auditEventRepository.countEventsBy(column, filter);
        int eventsWithValue = eventCounts.values().stream().mapToInt(Integer::intValue).sum();
        return eventsWithValue == totalEvents ? eventCounts.size() : null;
    }

    public Map<String, Integer> countStatusChanges(AuditEventQueryFilter filter) {
        return auditEventRepository.countStatusChanges(filter);
    }

    public Map<String, Integer> countChildren(List<String> eventIds) {
        return auditEventRepository.countEventsBy(AuditEventCountColumn.PARENT_EVENT_ID, childrenOf(eventIds));
    }

    private AuditEventQueryFilter childrenOf(List<String> eventIds) {
        AuditEventFilterCriteria children = AuditEventFilterCriteria.builder().parentEventIds(eventIds).build();
        return filterFactory.create(children);
    }

    public List<String> findParentsOfResults(AuditEventSummary run) {
        String runEventId = run.getEventId();
        if (!PARENTS_OF_DEVICE_EVENTS.contains(run.getAction())) {
            return List.of(runEventId);
        }
        AuditEventFilterCriteria eventsPerDevice = AuditEventFilterCriteria.builder()
                .parentEventIds(List.of(runEventId))
                .actions(ONE_EVENT_PER_DEVICE)
                .build();
        Map<String, Integer> sent =
                auditEventRepository.countEventsBy(AuditEventCountColumn.ID, filterFactory.create(eventsPerDevice));
        return Stream.concat(Stream.of(runEventId), sent.keySet().stream()).toList();
    }

    public AuditEventResultCounts countResultsByOutcome(List<String> parentEventIds) {
        return auditEventRepository.countResultsByOutcome(childrenOf(parentEventIds));
    }

    public Set<String> findDevicesWithResult(List<String> parentEventIds) {
        return auditEventRepository.findDevicesWithResult(childrenOf(parentEventIds));
    }

    /**
     * Finds the failed results that have a later success stored: for the same device, under the same parent event. A
     * device gets a success after a failure in two cases:
     * <ul>
     *     <li>the script timed out, but the device answered later that it worked;</li>
     *     <li>the action failed, then was tried again and succeeded.</li>
     * </ul>
     * A failure that came after the success is not returned, because the action did fail in the end. For example, a
     * Windows update was installed, but the restart could not finish it and Windows removed it.
     * <p>
     * When a device got several OS updates at once, the success may belong to another update than the failure.
     *
     * @return the ids of these failed events
     */
    public Set<String> findFailuresWithLaterSuccess(List<? extends AuditEventSummary> events) {
        List<? extends AuditEventSummary> failed = events.stream()
                .filter(event -> event.getParentEventId() != null && DEVICE_RESULTS.contains(event.getAction()))
                .filter(event -> event.getOutcome() != AuditOutcome.SUCCESS)
                .toList();
        if (failed.isEmpty()) {
            return Set.of();
        }
        List<String> parentEventIds = failed.stream().map(AuditEventSummary::getParentEventId).distinct().toList();
        List<String> deviceIds = failed.stream().map(AuditEventSummary::getDeviceId).distinct().toList();
        AuditEventFilterCriteria successes = AuditEventFilterCriteria.builder()
                .parentEventIds(parentEventIds)
                .deviceIds(deviceIds)
                .actions(DEVICE_RESULTS)
                .outcomes(List.of(AuditOutcome.SUCCESS))
                .build();
        List<AuditEventProjection> succeeded =
                auditEventRepository.findDeviceResults(filterFactory.create(successes));
        return failed.stream()
                .filter(event -> succeeded.stream().anyMatch(success -> succeededLater(event, success)))
                .map(AuditEventSummary::getEventId)
                .collect(Collectors.toSet());
    }

    private static boolean succeededLater(AuditEventSummary failed, AuditEventProjection success) {
        return isSameTaskOnSameDevice(failed, success) && success.getOccurredAt().isAfter(failed.getOccurredAt());
    }

    private static boolean isSameTaskOnSameDevice(AuditEventSummary failed, AuditEventProjection success) {
        return failed.getParentEventId().equals(success.getParentEventId())
                && failed.getDeviceId().equals(success.getDeviceId())
                && failed.getTargetId().equals(success.getTargetId());
    }

    public Set<String> findEventsWithFailedDescendants(List<String> rootEventIds) {
        if (rootEventIds.isEmpty()) {
            return Set.of();
        }
        AuditEventFilterCriteria failedDescendants = AuditEventFilterCriteria.builder()
                .rootEventIds(rootEventIds)
                .outcomes(List.of(AuditOutcome.FAILURE, AuditOutcome.REFUSED))
                .build();
        return auditEventRepository
                .countEventsBy(AuditEventCountColumn.ROOT_EVENT_ID, filterFactory.create(failedDescendants))
                .keySet();
    }
}
