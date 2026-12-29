package com.openframe.api.service;

import com.github.f4b6a3.ulid.UlidCreator;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventSummary;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.pinot.model.AuditEventCountColumn;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventResultCounts;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventQueryServiceTest {

    private static final Instant FROM = Instant.parse("2026-09-02T10:00:00Z");
    private static final Instant SUCCEEDED_AT = Instant.parse("2026-10-02T10:00:00Z");

    @Mock private PinotAuditEventRepository auditEventRepository;
    @Mock private AuditEventQueryFilterFactory filterFactory;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditEventViewMapper mapper;
    @InjectMocks private AuditEventQueryService service;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void openEvent_idFromBeforeTheSearchablePeriod_refusesAsArchived() {
        String eventId = UlidCreator.getUlid(FROM.minusMillis(1).toEpochMilli()).toString();
        notStored(eventId);

        assertThatThrownBy(() -> service.openEvent(eventId))
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event is older than 92 days and is in the archive: " + eventId)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(ErrorCode.AUDIT_EVENT_ARCHIVED);
    }

    @Test
    void openEvent_idFromTheStartOfTheSearchablePeriod_refusesAsNotFound() {
        String eventId = UlidCreator.getUlid(FROM.toEpochMilli()).toString();
        notStored(eventId);

        assertThatThrownBy(() -> service.openEvent(eventId))
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event not found: " + eventId);
    }

    @Test
    void viewEvent_notFound_answersNothing() {
        notStored("event-1");

        assertThat(service.viewEvent("event-1")).isEmpty();
    }

    @Test
    void openEvent_eventOfAnotherCustomer_refusesAsNotFound() {
        // setup
        searchableTenant();
        signInLimitedToOneCustomer();
        AuditEventProjection other = AuditEventProjection.builder().id("event-1").organizationId("org-a").build();
        when(auditEventRepository.findEventsByIds("tenant-1", List.of("event-1"), FROM)).thenReturn(List.of(other));

        // execution and verifications
        assertThatThrownBy(() -> service.openEvent("event-1"))
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event not found: event-1");
    }

    @Test
    void findSummary_storedEvent_isReturned() {
        // setup
        searchableTenant();
        AuditEventProjection stored = AuditEventProjection.builder().id("event-1").build();
        when(auditEventRepository.findEventsByIds("tenant-1", List.of("event-1"), FROM)).thenReturn(List.of(stored));
        AuditEventSummary summary = AuditEventSummary.builder().eventId("event-1").build();
        when(mapper.toSummary(stored)).thenReturn(summary);

        // execution
        Optional<AuditEventSummary> found = service.findSummary("event-1");

        // verifications
        assertThat(found).contains(summary);
    }

    @Test
    void countChildren_eventWithChildren_countsThemByTheirParent() {
        // setup
        AuditEventQueryFilter children = childrenOf("event-1");
        when(auditEventRepository.countEventsBy(AuditEventCountColumn.PARENT_EVENT_ID, children))
                .thenReturn(Map.of("event-1", 1));

        // execution
        Map<String, Integer> counts = service.countChildren(List.of("event-1"));

        // verifications
        assertThat(counts).containsExactly(Map.entry("event-1", 1));
    }

    @Test
    void findEventsWithFailedDescendants_failedOrRefusedDescendant_returnsItsRootEvent() {
        // setup
        AuditEventFilterCriteria failedDescendants = AuditEventFilterCriteria.builder()
                .rootEventIds(List.of("event-1", "event-2"))
                .outcomes(List.of(AuditOutcome.FAILURE, AuditOutcome.REFUSED))
                .build();
        AuditEventQueryFilter filter = AuditEventQueryFilter.builder().tenantId("tenant-1").build();
        when(filterFactory.create(failedDescendants)).thenReturn(filter);
        when(auditEventRepository.countEventsBy(AuditEventCountColumn.ROOT_EVENT_ID, filter))
                .thenReturn(Map.of("event-1", 1));

        // execution
        Set<String> withFailedDescendants =
                service.findEventsWithFailedDescendants(List.of("event-1", "event-2"));

        // verifications
        assertThat(withFailedDescendants).containsExactly("event-1");
    }

    @Test
    void findDetails_callerLimitedToACustomer_leavesOutEventsOfOthers() {
        // setup
        searchableTenant();
        signInLimitedToOneCustomer();
        AuditEventProjection own = AuditEventProjection.builder().id("event-1").organizationId("org-b").build();
        AuditEventProjection other = AuditEventProjection.builder().id("event-2").organizationId("org-a").build();
        when(auditEventRepository.findEventsByIds("tenant-1", List.of("event-1", "event-2"), FROM))
                .thenReturn(List.of(own, other));
        AuditEventDetails details = AuditEventDetails.builder().eventId("event-1").build();
        when(mapper.toDetails(own)).thenReturn(details);

        // execution
        List<AuditEventDetails> found = service.findDetails(List.of("event-1", "event-2"));

        // verifications
        assertThat(found).containsExactly(details);
    }

    @Test
    void countByTechnician_anotherActorTypeAsked_countsTechniciansAnyway() {
        // setup
        AuditEventQueryFilter mingoEvents =
                AuditEventQueryFilter.builder().tenantId("tenant-1").actorTypes(List.of("MINGO")).build();
        AuditEventQueryFilter technicianEvents =
                AuditEventQueryFilter.builder().tenantId("tenant-1").actorTypes(List.of("USER")).build();
        when(auditEventRepository.countEventsBy(AuditEventCountColumn.ACTOR_NAME, technicianEvents))
                .thenReturn(Map.of("Tom Reyes", 2));

        // execution
        Map<String, Integer> technicians = service.countByTechnician(mingoEvents);

        // verifications
        assertThat(technicians).containsExactly(Map.entry("Tom Reyes", 2));
    }

    @Test
    void countDistinct_severalEventsOfOneDevice_countsTheDeviceOnce() {
        // setup
        AuditEventQueryFilter filter = AuditEventQueryFilter.builder().tenantId("tenant-1").build();
        when(auditEventRepository.countEventsBy(AuditEventCountColumn.DEVICE_ID, filter))
                .thenReturn(Map.of("machine-1", 3, "machine-2", 1));

        // execution
        Integer devices = service.countDistinct(AuditEventCountColumn.DEVICE_ID, filter, 4);

        // verifications
        assertThat(devices).isEqualTo(2);
    }

    @Test
    void countDistinct_someEventsWithoutADevice_givesNoNumber() {
        // setup
        AuditEventQueryFilter filter = AuditEventQueryFilter.builder().tenantId("tenant-1").build();
        when(auditEventRepository.countEventsBy(AuditEventCountColumn.DEVICE_ID, filter))
                .thenReturn(Map.of("machine-1", 3));

        // execution
        Integer devices = service.countDistinct(AuditEventCountColumn.DEVICE_ID, filter, 4);

        // verifications
        assertThat(devices).isNull();
    }

    @Test
    void countResultsByOutcome_severalParents_countsTheChildrenOfAllOfThem() {
        // setup
        AuditEventResultCounts stored = new AuditEventResultCounts(Map.of("FAILURE", 2), 0);
        AuditEventQueryFilter children = childrenOf("run-1", "sent-1");
        when(auditEventRepository.countResultsByOutcome(children)).thenReturn(stored);

        // execution
        AuditEventResultCounts counts = service.countResultsByOutcome(List.of("run-1", "sent-1"));

        // verifications
        assertThat(counts).isEqualTo(stored);
    }

    @ParameterizedTest
    @ValueSource(strings = {"software.install", "software.update", "software.adopt", "device.client.update",
            "device.tool_agent.update", "device.feature_flags.set"})
    void findParentsOfResults_sentDeviceByDevice_returnsTheRunAndEachDevicesEvent(String action) {
        // setup
        AuditEventSummary run = AuditEventSummary.builder().eventId("run-1").action(action).build();
        AuditEventFilterCriteria eventsPerDevice = AuditEventFilterCriteria.builder()
                .parentEventIds(List.of("run-1"))
                .actions(List.of("software.install", "software.update", "software.adopt", "device.delivery.run"))
                .build();
        AuditEventQueryFilter filter = AuditEventQueryFilter.builder().tenantId("tenant-1").build();
        when(filterFactory.create(eventsPerDevice)).thenReturn(filter);
        when(auditEventRepository.countEventsBy(AuditEventCountColumn.ID, filter)).thenReturn(Map.of("sent-1", 1));

        // execution
        List<String> parentsOfResults = service.findParentsOfResults(run);

        // verifications
        assertThat(parentsOfResults).containsExactly("run-1", "sent-1");
    }

    @Test
    void findParentsOfResults_scriptRun_returnsOnlyTheRunWithoutAQuery() {
        // setup
        AuditEventSummary run = AuditEventSummary.builder().eventId("run-1").action("script.run").build();

        // execution
        List<String> parentsOfResults = service.findParentsOfResults(run);

        // verifications
        assertThat(parentsOfResults).containsExactly("run-1");
        verifyNoInteractions(auditEventRepository);
    }

    @Test
    void findEventsWithFailedDescendants_noEvents_readsNothing() {
        // execution
        Set<String> withFailedDescendants = service.findEventsWithFailedDescendants(List.of());

        // verifications
        assertThat(withFailedDescendants).isEmpty();
        verifyNoInteractions(auditEventRepository);
    }

    @Test
    void findEventsWithDetails_anyFilter_readsDetailsAndChangesTogetherWithTheEvents() {
        // setup
        AuditEventQueryFilter asked = AuditEventQueryFilter.builder().tenantId("tenant-1").build();
        AuditEventQueryFilter withEverything =
                AuditEventQueryFilter.builder().tenantId("tenant-1").withDetails(true).withChanges(true).build();
        AuditEventProjection stored = AuditEventProjection.builder().id("event-1").build();
        AuditEventDetails details = AuditEventDetails.builder().eventId("event-1").occurredAt(FROM).build();
        when(auditEventRepository.findEvents(withEverything, "DESC", null, 11)).thenReturn(List.of(stored));
        when(mapper.toDetails(stored)).thenReturn(details);
        CursorPaginationCriteria tenEvents = CursorPaginationCriteria.builder().limit(10).build();

        // execution
        GenericQueryResult<AuditEventDetails> page =
                service.findEventsWithDetails(asked, SortDirection.DESC, tenEvents);

        // verifications
        assertThat(page.getItems()).containsExactly(details);
    }

    @Test
    void findDevicesWithResult_severalParents_looksAtTheChildrenOfAllOfThem() {
        // setup
        AuditEventQueryFilter children = childrenOf("run-1", "sent-1");
        when(auditEventRepository.findDevicesWithResult(children)).thenReturn(Set.of("machine-1"));

        // execution
        Set<String> devices = service.findDevicesWithResult(List.of("run-1", "sent-1"));

        // verifications
        assertThat(devices).containsExactly("machine-1");
    }

    @Test
    void findFailuresWithLaterSuccess_oneOfTwoScriptsOnADeviceAnsweredLater_returnsOnlyThatOne() {
        // setup
        AuditEventSummary answeredLater = result("execution.expire", AuditOutcome.FAILURE)
                .eventId("expired-1").targetId("script-run-1").deviceId("machine-1").build();
        AuditEventSummary silent = result("execution.expire", AuditOutcome.FAILURE)
                .eventId("expired-2").targetId("script-run-2").deviceId("machine-1").build();
        succeeded(List.of("run-1"), List.of("machine-1"), success("script-run-1"));

        // execution
        Set<String> succeededLater = service.findFailuresWithLaterSuccess(List.of(answeredLater, silent));

        // verifications
        assertThat(succeededLater).containsExactly("expired-1");
    }

    @Test
    void findFailuresWithLaterSuccess_deviceSucceededUnderOneOfTwoEvents_returnsOnlyTheFailureOfThatEvent() {
        // setup
        AuditEventSummary answeredLater = result("device.delivery.end", AuditOutcome.FAILURE)
                .eventId("delivery-1").targetId("machine-1").deviceId("machine-1").build();
        AuditEventSummary silent = result("device.delivery.end", AuditOutcome.FAILURE)
                .eventId("delivery-2").parentEventId("run-2").targetId("machine-1").deviceId("machine-1").build();
        succeeded(List.of("run-1", "run-2"), List.of("machine-1"), success("machine-1"));

        // execution
        Set<String> succeededLater = service.findFailuresWithLaterSuccess(List.of(answeredLater, silent));

        // verifications
        assertThat(succeededLater).containsExactly("delivery-1");
    }

    @Test
    void findFailuresWithLaterSuccess_oneOfTwoDevicesUpdatedLater_returnsOnlyThatDevice() {
        // setup
        AuditEventSummary answeredLater = result("device.delivery.end", AuditOutcome.FAILURE)
                .eventId("delivery-1").targetId("machine-1").deviceId("machine-1").build();
        AuditEventSummary silent = result("device.delivery.end", AuditOutcome.FAILURE)
                .eventId("delivery-2").targetId("machine-2").deviceId("machine-2").build();
        succeeded(List.of("run-1"), List.of("machine-1", "machine-2"), success("machine-1"));

        // execution
        Set<String> succeededLater = service.findFailuresWithLaterSuccess(List.of(answeredLater, silent));

        // verifications
        assertThat(succeededLater).containsExactly("delivery-1");
    }

    @Test
    void findFailuresWithLaterSuccess_installedUpdateFailedAtTheRestart_returnsNothing() {
        // setup
        AuditEventSummary failedAtRestart = result("device.delivery.end", AuditOutcome.FAILURE)
                .eventId("delivery-1").targetId("machine-1").deviceId("machine-1")
                .occurredAt(SUCCEEDED_AT.plusSeconds(1)).build();
        succeeded(List.of("run-1"), List.of("machine-1"), success("machine-1"));

        // execution
        Set<String> succeededLater = service.findFailuresWithLaterSuccess(List.of(failedAtRestart));

        // verifications
        assertThat(succeededLater).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("eventsThatAreNoFailedResult")
    void findFailuresWithLaterSuccess_noFailedResult_readsNothing(AuditEventSummary event) {
        // execution
        Set<String> succeededLater = service.findFailuresWithLaterSuccess(List.of(event));

        // verifications
        assertThat(succeededLater).isEmpty();
        verifyNoInteractions(auditEventRepository);
    }

    private static Stream<AuditEventSummary> eventsThatAreNoFailedResult() {
        AuditEventSummary success = result("execution.end", AuditOutcome.SUCCESS).build();
        AuditEventSummary notSent = result("software.install", AuditOutcome.REFUSED).build();
        AuditEventSummary withoutParent =
                AuditEventSummary.builder().action("execution.end").outcome(AuditOutcome.FAILURE).build();
        return Stream.of(success, notSent, withoutParent);
    }

    private static AuditEventSummary.AuditEventSummaryBuilder<?, ?> result(String action, AuditOutcome outcome) {
        return AuditEventSummary.builder().action(action).outcome(outcome).parentEventId("run-1")
                .occurredAt(SUCCEEDED_AT.minusSeconds(1));
    }

    private static AuditEventProjection success(String targetId) {
        return AuditEventProjection.builder()
                .parentEventId("run-1")
                .deviceId("machine-1")
                .targetId(targetId)
                .occurredAt(SUCCEEDED_AT)
                .build();
    }

    private void succeeded(List<String> parentEventIds, List<String> deviceIds, AuditEventProjection success) {
        AuditEventFilterCriteria successes = AuditEventFilterCriteria.builder()
                .parentEventIds(parentEventIds)
                .deviceIds(deviceIds)
                .actions(List.of("execution.end", "execution.expire", "device.delivery.end"))
                .outcomes(List.of(AuditOutcome.SUCCESS))
                .build();
        AuditEventQueryFilter filter = AuditEventQueryFilter.builder().tenantId("tenant-1").build();
        when(filterFactory.create(successes)).thenReturn(filter);
        when(auditEventRepository.findDeviceResults(filter)).thenReturn(List.of(success));
    }

    private static void signInLimitedToOneCustomer() {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.READ_ONLY.getId(),
                BuiltInRole.READ_ONLY.getTemplateLevels(), CustomerScope.of(Set.of("org-b")));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    private AuditEventQueryFilter childrenOf(String... parentEventIds) {
        List<String> parents = List.of(parentEventIds);
        AuditEventFilterCriteria children = AuditEventFilterCriteria.builder().parentEventIds(parents).build();
        AuditEventQueryFilter filter =
                AuditEventQueryFilter.builder().tenantId("tenant-1").parentEventIds(parents).build();
        when(filterFactory.create(children)).thenReturn(filter);
        return filter;
    }

    private void searchableTenant() {
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        when(filterFactory.searchableFrom()).thenReturn(FROM);
    }

    private void notStored(String eventId) {
        searchableTenant();
        when(auditEventRepository.findEventsByIds("tenant-1", List.of(eventId), FROM)).thenReturn(List.of());
    }
}
