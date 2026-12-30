package com.openframe.audit;

import com.github.f4b6a3.ulid.Ulid;
import com.openframe.audit.targets.AuditTarget;
import com.openframe.audit.targets.AuditTargetRegistry;
import com.openframe.audit.targets.AuditTargetRepository;
import com.openframe.audit.targets.LoadedTarget;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.service.AuditDocumentConverter;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditedMethodRunnerTest {

    private static final String TICKET_ID = "ticket-1";
    private static final String TENANT_ID = "tenant-1";
    private static final AuditTarget<Ticket> TICKET_TARGET =
            AuditTarget.of(AuditTargetType.TICKET, Ticket.class, Ticket::getTitle)
                    .withOrganizationId(Ticket::getOrganizationId)
                    .withDeviceId(Ticket::getDeviceId)
                    .withIgnoredFields(Set.of("lastActivityAt"))
                    .withMaskedFields(Set.of("description", "consents.nonce"));
    private static final List<AuditTarget<?>> TICKET_TARGETS = List.of(TICKET_TARGET);
    private static final String CONNECTION_ID = "connection-1";
    private static final AuditTarget<Document> CONNECTION_TARGET =
            AuditTarget.of(AuditTargetType.DIRECTORY_CONNECTION, Document.class,
                            connection -> connection.getString("name"))
                    .withChildActions(Map.of("writesEnabled", AuditAction.DIRECTORY_WRITES_ENABLE));
    private static final List<AuditTarget<?>> CONNECTION_TARGETS = List.of(CONNECTION_TARGET);
    private static final String HOOK_ID = "hook-1";
    private static final AuditTarget<Document> HOOK =
            AuditTarget.of(AuditTargetType.WEBHOOK_ENDPOINT, Document.class, hook -> hook.getString("name"))
                    .withShownFields(Map.of("url", hook -> "…" + StringUtils.right(hook.getString("url"), 4)));
    private static final ActionOutcome SUCCEEDED = new ActionOutcome(AuditOutcome.SUCCESS, null);
    private static final AuditContext REQUEST_CONTEXT = new AuditContext(AuditActor.staff("staff-1"),
            new AuditRequestInfo("203.0.113.1", "Chrome", "request-1", "session-1"), null);
    private static final AuditActor TYPED_EMAIL =
            new AuditActor(AuditActorType.USER, null, null, "ann@acme.test", List.of(), null, null, null);
    private static final String SLOT = "pr-42:tenant-1";

    @Mock private AuditTargetRegistry targets;
    @Mock private AuditTargetRepository targetRepository;
    @Mock private AuditOutcomeResolver outcomeResolver;
    @Mock private AuditRecorder recorder;
    @Mock private AuditEventWriter writer;
    @Mock private AuditDocumentConverter documentConverter;
    @Captor private ArgumentCaptor<AuditEntry> entryCaptor;
    @Captor private ArgumentCaptor<AuditContext> contextCaptor;
    @Captor private ArgumentCaptor<AuditContext> declaredCaptor;

    private AuditedMethodRunner runner;
    private int detailReads;

    @BeforeEach
    void setUp() {
        runner = new AuditedMethodRunner(targets, targetRepository, outcomeResolver, recorder, writer, documentConverter, true);
    }

    @Test
    void run_updateChangedAField_recordsTheChangeWithItsValuesBeforeAndAfter() {
        ticketIdKnown();
        runsTheWork();
        succeeds("archived");
        updated(new Document("statusKind", "OPEN"), new Document("statusKind", "ARCHIVED"));

        String result = runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> "archived");

        assertThat(result).isEqualTo("archived");
        AuditEntry entry = recordedEntry();
        assertThat(entry)
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetType,
                        AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(AuditAction.TICKET_ARCHIVE, AuditOutcome.SUCCESS, AuditTargetType.TICKET, TICKET_ID,
                        null);
        assertThat(entry.getChanges()).containsExactly(Map.entry("statusKind", new AuditChange("OPEN", "ARCHIVED")));
    }

    @Test
    void run_maskedFieldChanged_hidesBothValues() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("description", "old text"), new Document("description", "new text"));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry().getChanges())
                .containsExactly(Map.entry("description", new AuditChange("[changed]", "[changed]")));
    }

    @Test
    void run_onlyAFieldTheTargetIgnoresChanged_recordsNothingAndReturnsTheResult() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("lastActivityAt", "10:00"), new Document("lastActivityAt", "10:05"));

        noChildrenRecorded();

        String result = runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(result).isEqualTo("saved");
        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_onlyTheVersionCounterChanged_recordsNothing() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("version", 1L), new Document("version", 2L));

        noChildrenRecorded();

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"_id", "updatedAt", "statusChangedAt", "lastModifiedBy", "updatedBy"})
    void run_onlyATechnicalFieldChanged_recordsNothing(String field) {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document(field, "v1"), new Document(field, "v2"));

        noChildrenRecorded();

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_fieldNamedVersionThatIsNotTheVersionCounterChanged_recordsTheChange() {
        runsTheWork();
        succeeds("saved");
        connectionUpdated(connection(true).append("version", "BETA"), connection(true).append("version", "PROD"));

        runner.run(AuditAction.DIRECTORY_CONNECTION_UPDATE, CONNECTION_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("version", new AuditChange("BETA", "PROD")));
    }

    @Test
    void run_fieldAddedAndAnotherRemoved_recordsTheMissingSidesAsNull() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("phone", "555-0100"), new Document("email", "help@acme.test"));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(
                Map.entry("email", new AuditChange(null, "help@acme.test")),
                Map.entry("phone", new AuditChange("555-0100", null)));
    }

    @Test
    void run_updateRenamedAndMovedTheTarget_takesNameCustomerAndDeviceFromTheCopyAfterTheCall() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        Ticket before = ticket("Printer offline", "org-1", "device-1");
        Ticket after = ticket("Lobby printer offline", "org-2", "device-2");
        stored(before, after);
        writesFields(before, new Document("title", "Printer offline"));
        writesFields(after, new Document("title", "Lobby printer offline"));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Lobby printer offline", "org-2", "device-2");
    }

    @Test
    void run_updateChangedNothing_recordsNothing() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("statusKind", "OPEN"), new Document("statusKind", "OPEN"));

        noChildrenRecorded();

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_updateChangedNothingButAnEventWasRecordedUnderIt_recordsTheEvent() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("statusKind", "OPEN"), new Document("statusKind", "OPEN"));
        when(writer.stopTrackingChildrenOf(any())).thenReturn(true);

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        AuditEntry entry = recordedEntry();
        assertThat(entry).extracting(AuditEntry::getAction, AuditEntry::getChanges)
                .containsExactly(AuditAction.TICKET_UPDATE, null);
        verify(writer).stopTrackingChildrenOf(entry.getId());
    }

    @Test
    void run_updateRefusedInItsResultChangedNothing_recordsTheRefusal() {
        ticketIdKnown();
        runsTheWork();
        when(outcomeResolver.ofResult("refused"))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Ticket is archived"));
        updated(new Document("statusKind", "OPEN"), new Document("statusKind", "OPEN"));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "refused");

        assertThat(recordedEntry())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::getChanges)
                .containsExactly(AuditOutcome.REFUSED, "Ticket is archived", null);
    }

    @Test
    void run_withARequestContext_declaresTheEventsUlidAsParentToTheWork() {
        runsTheWork();
        succeeds("archived");
        when(recorder.context()).thenReturn(REQUEST_CONTEXT);

        runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> "archived");

        String eventId = recordedEntry().getId();
        assertThat(Ulid.isValid(eventId)).isTrue();
        assertThat(declaredContext()).isEqualTo(REQUEST_CONTEXT.withParent(eventId));
    }

    @Test
    void run_targetIdInTheResult_recordsTheCreatedTargetReadOnceAfterTheCall() {
        runsTheWork();
        succeeds("ticket-2");
        when(targets.find(AuditTargetType.TICKET)).thenReturn(TICKET_TARGETS);
        when(targetRepository.load(TICKET_TARGETS, "ticket-2"))
                .thenReturn(loaded(ticket("New ticket", "org-1", "device-1")));

        String result = runner.run(ticketIdInResult(), () -> "ticket-2");

        assertThat(result).isEqualTo("ticket-2");
        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetId, AuditEntry::getTargetName, AuditEntry::getChanges)
                .containsExactly("ticket-2", "New ticket", null);
        verifyTheTargetWasReadOnceAfterTheWork("ticket-2");
    }

    @Test
    void run_targetIdInTheResult_takesTheIdFromTheResultNotFromTheServedTenant() {
        runsTheWork();
        succeeds("ticket-2");
        lenient().when(writer.targetIdOf(AuditTargetType.TICKET, null)).thenReturn("tenant-1");

        runner.run(ticketIdInResult(), () -> "ticket-2");

        assertThat(recordedEntry().getTargetId()).isEqualTo("ticket-2");
    }

    @Test
    void run_targetTypeWithTwoRecordKinds_readsItAfterTheCallOnlyAsTheKindFoundBefore() {
        AuditTarget<Document> otherKind = AuditTarget.of(AuditTargetType.TICKET, Document.class, _ -> null);
        List<AuditTarget<?>> twoKinds = List.of(otherKind, TICKET_TARGET);
        Ticket before = ticket("Printer offline", "org-1", "device-1");
        Ticket after = ticket("Printer offline, edited", "org-1", "device-1");
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        when(targets.find(AuditTargetType.TICKET)).thenReturn(twoKinds);
        when(targetRepository.load(twoKinds, TICKET_ID)).thenReturn(loaded(before));
        when(targetRepository.load(TICKET_TARGETS, TICKET_ID)).thenReturn(loaded(after));
        writesFields(before, new Document("title", "Printer offline"));
        writesFields(after, new Document("title", "Printer offline, edited"));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry().getTargetName()).isEqualTo("Printer offline, edited");
        verify(targetRepository).load(twoKinds, TICKET_ID);
    }

    @Test
    void run_targetGoneAfterTheCall_namesItFromTheCopyBeforeTheCall() {
        ticketIdKnown();
        runsTheWork();
        succeeds("archived");
        stored(ticket("Printer offline", "org-1", "device-1"), null);

        runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> "archived");

        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Printer offline", "org-1", "device-1");
    }

    @Test
    void run_workThrows_recordsItsOutcomeAndRethrowsIt() {
        runsTheWork();
        ForbiddenException refusal = refusedByTheResolver();

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(recordedEntry())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AuditAction.TICKET_ARCHIVE, AuditOutcome.REFUSED, "Only admins can archive tickets");
    }

    @Test
    void run_workThrowsAfterChangingTheTarget_recordsTheFailureWithTheChangedFields() {
        ticketIdKnown();
        runsTheWork();
        updated(new Document("statusKind", "OPEN"), new Document("statusKind", "ARCHIVED"));
        ForbiddenException refusal = refusedByTheResolver();

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(recordedEntry())
                .extracting(AuditEntry::getOutcome, AuditEntry::getTargetName, AuditEntry::getChanges)
                .containsExactly(AuditOutcome.REFUSED, "Printer offline, edited",
                        Map.of("statusKind", new AuditChange("OPEN", "ARCHIVED")));
    }

    @Test
    void run_workThrowsBeforeChangingTheTarget_recordsTheFailureWithoutChanges() {
        ticketIdKnown();
        runsTheWork();
        updated(new Document("statusKind", "OPEN"), new Document("statusKind", "OPEN"));
        ForbiddenException refusal = refusedByTheResolver();

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(recordedEntry())
                .extracting(AuditEntry::getOutcome, AuditEntry::getChanges)
                .containsExactly(AuditOutcome.REFUSED, null);
    }

    @Test
    void alreadyRecorded_failureOfAuditedWork_isTrue() {
        runsTheWork();
        ForbiddenException refusal = refusedByTheResolver();
        when(recorder.recordAudited(any(), any())).thenReturn(true);

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(runner.alreadyRecorded(refusal)).isTrue();
    }

    @Test
    void alreadyRecorded_failureWhoseEventWasNotStored_isFalse() {
        runsTheWork();
        ForbiddenException refusal = refusedByTheResolver();
        when(recorder.recordAudited(any(), any())).thenReturn(false);

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(runner.alreadyRecorded(refusal)).isFalse();
    }

    @Test
    void run_refusalWithAnOnceKey_recordsItOnceUnderTheKeyAndTheKindOfTheRefusal() {
        runsTheWork();
        ForbiddenException refusal = refusedByTheResolver();

        assertThatThrownBy(() -> runner.run(repeatsOncePerClient(), () -> {
            throw refusal;
        })).isSameAs(refusal);

        verify(recorder).recordAuditedOnce(any(), eq("203.0.113.1:ForbiddenException"), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void alreadyRecorded_refusalWithAnOnceKey_isWhetherTheOnceCheckStoredIt(boolean stored) {
        runsTheWork();
        ForbiddenException refusal = refusedByTheResolver();
        when(recorder.recordAuditedOnce(any(), any(), any())).thenReturn(stored);

        assertThatThrownBy(() -> runner.run(repeatsOncePerClient(), () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(runner.alreadyRecorded(refusal)).isEqualTo(stored);
    }

    @Test
    void run_refusalNamingItsAuditReasonWithAnOnceKey_recordsItOnceUnderThatReason() {
        runsTheWork();
        AuditReasonException refusal = new AuditReasonException("User is active in another tenant: ann@acme.test");
        when(outcomeResolver.ofFailure(refusal)).thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "CANNOT_JOIN"));

        assertThatThrownBy(() -> runner.run(repeatsOncePerClient(), () -> {
            throw refusal;
        })).isSameAs(refusal);

        verify(recorder).recordAuditedOnce(any(), eq("203.0.113.1:CANNOT_JOIN"), any());
    }

    @Test
    void run_failureWithAnOnceKey_recordsEveryFailure() {
        runsTheWork();
        RuntimeException failure = new RuntimeException("Mongo primary unavailable");
        when(outcomeResolver.ofFailure(failure))
                .thenReturn(new ActionOutcome(AuditOutcome.FAILURE, "RuntimeException"));
        when(outcomeResolver.isThrottled(failure)).thenReturn(false);

        assertThatThrownBy(() -> runner.run(repeatsOncePerClient(), () -> {
            throw failure;
        })).isSameAs(failure);

        assertThat(recordedEntry().getOutcome()).isEqualTo(AuditOutcome.FAILURE);
    }

    @Test
    void run_throttledWithAnOnceKey_recordsItOncePerKey() {
        // setup
        runsTheWork();
        RuntimeException throttled = new RuntimeException("Too many requests");
        when(outcomeResolver.ofFailure(throttled))
                .thenReturn(new ActionOutcome(AuditOutcome.FAILURE, "Too many requests"));
        when(outcomeResolver.isThrottled(throttled)).thenReturn(true);

        // execution
        assertThatThrownBy(() -> runner.run(repeatsOncePerClient(), () -> {
            throw throttled;
        })).isSameAs(throttled);

        // verifications
        verify(recorder).recordAuditedOnce(any(), eq("203.0.113.1:RuntimeException"), any());
    }

    @Test
    void run_workThrows_recordsTheFailureUnderTheActorTheCallNamesWithoutAResult() {
        runsTheWork();
        when(recorder.context()).thenReturn(REQUEST_CONTEXT);
        ForbiddenException refusal = refusedByTheResolver();
        AuditCall call = taggedTicket().withActorOf(_ -> TYPED_EMAIL);

        assertThatThrownBy(() -> runner.run(call, () -> {
            throw refusal;
        })).isSameAs(refusal);

        verify(recorder).recordAudited(any(), eq(REQUEST_CONTEXT.withActor(TYPED_EMAIL)));
    }

    @Test
    void run_systemJobFailsAgainWhileItsFailureIsStored_recordsNothing() {
        runsTheWork();
        ForbiddenException refusal = refusedByTheResolver();
        when(recorder.systemJobKey()).thenReturn(SLOT);
        when(recorder.storeUnresolvedFailureOnce(eq(AuditAction.TICKET_TAG_ADD), eq(AuditOutcome.REFUSED), eq(SLOT),
                any())).thenReturn(false);

        assertThatThrownBy(() -> runner.run(taggedTicket(), () -> {
            throw refusal;
        })).isSameAs(refusal);

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_systemJobSucceeds_resolvesItsFailure() {
        runsTheWork();
        succeeds("added");
        when(recorder.systemJobKey()).thenReturn(SLOT);

        runner.run(taggedTicket(), () -> "added");

        verify(recorder).failureResolved(AuditAction.TICKET_TAG_ADD, SLOT);
    }

    @Test
    void run_systemJobRefusedInItsResult_keepsItsFailureUnresolved() {
        runsTheWork();
        when(outcomeResolver.ofResult("name taken"))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Name already taken"));
        when(recorder.systemJobKey()).thenReturn(SLOT);

        runner.run(taggedTicket(), () -> "name taken");

        verify(recorder, never()).failureResolved(AuditAction.TICKET_TAG_ADD, SLOT);
    }

    @Test
    void run_workThrowsAndTheTargetIsGoneAfterIt_namesTheTargetFromTheReadBefore() {
        ticketIdKnown();
        runsTheWork();
        stored(ticket("Printer offline", "org-1", "device-1"), null);
        ForbiddenException refusal = refusedByTheResolver();

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(recordedEntry().getTargetName()).isEqualTo("Printer offline");
    }

    @Test
    void run_workThrows_givesTheFailureEventTheIdDeclaredToTheWork() {
        runsTheWork();
        when(recorder.context()).thenReturn(REQUEST_CONTEXT);
        RuntimeException failure = new RuntimeException("Fleet did not answer");
        when(outcomeResolver.ofFailure(failure))
                .thenReturn(new ActionOutcome(AuditOutcome.FAILURE, "RuntimeException"));

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> {
            throw failure;
        })).isSameAs(failure);

        assertThat(recordedEntry().getId()).isEqualTo(declaredContext().parentEventId());
    }

    @Test
    void run_compareOffAndWorkThrows_namesTheTargetFromAReadAfterTheFailure() {
        ticketIdKnown();
        runsTheWork();
        stored(ticket("Printer offline", "org-1", "device-1"));
        IllegalStateException refusal = new IllegalStateException("Tag already added");
        when(outcomeResolver.ofFailure(refusal))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Tag already added"));
        AuditCall call = AuditCall.of(AuditAction.TICKET_TAG_ADD, AuditTargetType.TICKET, TICKET_ID,
                Map.of("tagId", "tag-1")).withCompare(false);

        assertThatThrownBy(() -> runner.run(call, () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(recordedEntry().getTargetName()).isEqualTo("Printer offline");
        verifyTheTargetWasReadOnceAfterTheWork(TICKET_ID);
    }

    @Test
    void run_targetReadFails_recordsTheEventWithoutItsName() {
        ticketIdKnown();
        runsTheWork();
        succeeds("archived");
        when(targets.find(AuditTargetType.TICKET)).thenReturn(TICKET_TARGETS);
        when(targetRepository.load(TICKET_TARGETS, TICKET_ID))
                .thenThrow(new DataAccessResourceFailureException("Mongo primary unavailable"));

        String result = runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> "archived");

        assertThat(result).isEqualTo("archived");
        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly(TICKET_ID, null);
    }

    @Test
    void run_recordingFails_returnsTheResult() {
        runsTheWork();
        succeeds("archived");
        when(recorder.recordAudited(any(), any())).thenThrow(new IllegalStateException("Recorder failed"));

        String result = runner.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> "archived");

        assertThat(result).isEqualTo("archived");
    }

    @Test
    void run_compareOff_recordsTheNamedDetailsFromOneReadAfterTheCall() {
        ticketIdKnown();
        runsTheWork();
        succeeds("added");
        stored(ticket("Printer offline", "org-1", "device-1"));
        AuditCall call = AuditCall.of(AuditAction.TICKET_TAG_ADD, AuditTargetType.TICKET, TICKET_ID,
                Map.of("tagId", "tag-1")).withCompare(false);

        String result = runner.run(call, () -> "added");

        assertThat(result).isEqualTo("added");
        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getDetails)
                .containsExactly("Printer offline", Map.of("tagId", "tag-1"));
        verifyTheTargetWasReadOnceAfterTheWork(TICKET_ID);
    }

    @Test
    void runWhenChanged_workReportsNoChange_recordsNothing() {
        ticketIdKnown();
        runsTheWork();
        succeeds(false);
        noChildrenRecorded();

        boolean changed = runner.runWhenChanged(AuditAction.TICKET_TAG_ADD, AuditTargetType.TICKET, TICKET_ID,
                Map.of("tagId", "tag-1"), () -> false);

        assertThat(changed).isFalse();
        verifyNoInteractions(targetRepository);
        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_conditionNotMetButAnEventWasRecordedUnderIt_recordsTheEvent() {
        runsTheWork();
        succeeds("added");
        when(writer.stopTrackingChildrenOf(any())).thenReturn(true);
        AuditCall call = taggedTicket().withStoreIf(_ -> false);

        runner.run(call, () -> "added");

        assertThat(recordedEntry().getAction()).isEqualTo(AuditAction.TICKET_TAG_ADD);
    }

    @Test
    void run_conditionNotMetButTheResultIsARefusal_recordsTheRefusal() {
        runsTheWork();
        when(outcomeResolver.ofResult("name taken"))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Name already taken"));
        AuditCall call = taggedTicket().withStoreIf(_ -> false);

        runner.run(call, () -> "name taken");

        assertThat(recordedEntry()).extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AuditOutcome.REFUSED, "Name already taken");
    }

    @Test
    void runWhenChanged_workReportsAChange_recordsTheEventFromOneReadAfterTheCall() {
        ticketIdKnown();
        runsTheWork();
        succeeds(true);
        when(targets.find(AuditTargetType.TICKET)).thenReturn(TICKET_TARGETS);

        boolean changed = runner.runWhenChanged(AuditAction.TICKET_TAG_ADD, AuditTargetType.TICKET, TICKET_ID,
                Map.of("tagId", "tag-1"), () -> true);

        assertThat(changed).isTrue();
        assertThat(recordedEntry())
                .extracting(AuditEntry::getAction, AuditEntry::getDetails)
                .containsExactly(AuditAction.TICKET_TAG_ADD, Map.of("tagId", "tag-1"));
        verifyTheTargetWasReadOnceAfterTheWork(TICKET_ID);
    }

    @Test
    void run_sensitiveRead_readsTheTargetOnlyAfterTheCall() {
        ticketIdKnown();
        runsTheWork();
        succeeds("signed-url");
        stored(ticket("Printer offline", "org-1", "device-1"));

        runner.run(AuditAction.TICKET_ATTACHMENT_DOWNLOAD, TICKET_ID, () -> "signed-url");

        assertThat(recordedEntry().getTargetName()).isEqualTo("Printer offline");
        verifyTheTargetWasReadOnceAfterTheWork(TICKET_ID);
    }

    @Test
    void run_sameSensitiveReadTwiceBySameActor_recordsItOnce() {
        remembersRecordedReads();
        tenantIdKnown();
        runsTheWork();
        succeeds("signed-url");
        noChildrenRecorded();
        when(recorder.recordAudited(any(), any())).thenReturn(true);
        when(recorder.context()).thenReturn(REQUEST_CONTEXT);

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");
        String second = runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");

        assertThat(second).isEqualTo("signed-url");
        verify(recorder).recordAudited(any(), any());
    }

    @Test
    void run_sameClickedReadTwice_recordsBoth() {
        remembersRecordedReads();
        ticketIdKnown();
        runsTheWork();
        succeeds("signed-url");
        when(recorder.recordAudited(any(), any())).thenReturn(true);

        runner.run(AuditAction.TICKET_ATTACHMENT_DOWNLOAD, TICKET_ID, () -> "signed-url");
        runner.run(AuditAction.TICKET_ATTACHMENT_DOWNLOAD, TICKET_ID, () -> "signed-url");

        verify(recorder, times(2)).recordAudited(any(), any());
        verify(recorder, never()).markReadRecorded(any());
    }

    @Test
    void run_sameSensitiveReadByAnotherActor_recordsBoth() {
        remembersRecordedReads();
        tenantIdKnown();
        runsTheWork();
        succeeds("signed-url");
        when(recorder.recordAudited(any(), any())).thenReturn(true);
        when(recorder.context()).thenReturn(REQUEST_CONTEXT,
                new AuditContext(AuditActor.staff("staff-2"), REQUEST_CONTEXT.requestInfo(), null));

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");

        verify(recorder, times(2)).recordAudited(any(), any());
    }

    @Test
    void run_sameSensitiveReadTwiceAndTheFirstEventWasNotStored_recordsItAgain() {
        remembersRecordedReads();
        tenantIdKnown();
        runsTheWork();
        succeeds("signed-url");
        when(recorder.recordAudited(any(), any())).thenReturn(false);

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");

        verify(recorder, times(2)).recordAudited(any(), any());
    }

    @Test
    void run_sameSensitiveReadTwiceAndAnEventWasRecordedUnderTheSecond_recordsBoth() {
        remembersRecordedReads();
        tenantIdKnown();
        runsTheWork();
        succeeds("signed-url");
        when(recorder.recordAudited(any(), any())).thenReturn(true);
        when(writer.stopTrackingChildrenOf(any())).thenReturn(false, true);

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");

        verify(recorder, times(2)).recordAudited(any(), any());
    }

    @Test
    void run_sensitiveReadRefusedThenAnswered_recordsBoth() {
        remembersRecordedReads();
        tenantIdKnown();
        runsTheWork();
        when(outcomeResolver.ofResult("denied")).thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Not yours"));
        succeeds("signed-url");
        when(recorder.recordAudited(any(), any())).thenReturn(true);

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "denied");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "signed-url");

        assertThat(recordedEntries()).extracting(AuditEntry::getOutcome)
                .containsExactly(AuditOutcome.REFUSED, AuditOutcome.SUCCESS);
    }

    @Test
    void run_twoSensitiveReadsOfOneTarget_recordsBoth() {
        remembersRecordedReads();
        runsTheWork();
        succeeds("secret");
        when(recorder.recordAudited(any(), any())).thenReturn(true);
        when(writer.targetIdOf(AuditTargetType.TENANT, TENANT_ID)).thenReturn(TENANT_ID);

        runner.run(AuditAction.AGENT_REGISTRATION_SECRET_VIEW, TENANT_ID, () -> "secret");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, () -> "secret");

        assertThat(recordedEntries()).extracting(AuditEntry::getAction)
                .containsExactly(AuditAction.AGENT_REGISTRATION_SECRET_VIEW, AuditAction.AGENT_LOG_KEY_VIEW);
    }

    @Test
    void run_sensitiveReadsOfTwoTargets_recordsBoth() {
        remembersRecordedReads();
        runsTheWork();
        succeeds("signed-url");
        when(recorder.recordAudited(any(), any())).thenReturn(true);
        when(writer.targetIdOf(AuditTargetType.TENANT, "tenant-1")).thenReturn("tenant-1");
        when(writer.targetIdOf(AuditTargetType.TENANT, "tenant-2")).thenReturn("tenant-2");

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, "tenant-1", () -> "signed-url");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, "tenant-2", () -> "signed-url");

        assertThat(recordedEntries()).extracting(AuditEntry::getTargetId).containsExactly("tenant-1", "tenant-2");
    }

    @Test
    void run_readWithoutTargetTwice_recordsBoth() {
        remembersRecordedReads();
        runsTheWork();
        succeeds("events");
        when(recorder.recordAudited(any(), any())).thenReturn(true);

        runner.run(AuditCall.of(AuditAction.LOG_EVENT_VIEW, null), () -> "events");
        runner.run(AuditCall.of(AuditAction.LOG_EVENT_VIEW, null), () -> "events");

        verify(recorder, times(2)).recordAudited(any(), any());
    }

    @Test
    void run_auditOff_runsTheWorkWithoutRecording() {
        AuditedMethodRunner off = new AuditedMethodRunner(targets, targetRepository, outcomeResolver, recorder, writer, documentConverter, false);

        String result = off.run(AuditAction.TICKET_ARCHIVE, TICKET_ID, () -> "archived");

        assertThat(result).isEqualTo("archived");
        verifyNoInteractions(targets, targetRepository, outcomeResolver, recorder, writer, documentConverter);
    }

    @Test
    void run_storedRecordAndCallBothNameTheTarget_keepsTheStoredValues() {
        ticketIdKnown();
        runsTheWork();
        succeeds("added");
        stored(ticket("Printer offline", "org-1", "device-1"));

        runner.run(namedByTheCall(taggedTicket()), () -> "added");

        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Printer offline", "org-1", "device-1");
    }

    @Test
    void run_storedRecordNamesNoCustomerOrDevice_takesThemFromTheCall() {
        ticketIdKnown();
        runsTheWork();
        succeeds("added");
        stored(ticket("Printer offline", null, null));

        runner.run(namedByTheCall(taggedTicket()), () -> "added");

        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Printer offline", "org-9", "device-9");
    }

    @Test
    void run_targetWithoutLoader_takesNameCustomerAndDeviceFromTheCall() {
        runsTheWork();
        succeeds("deleted");
        when(writer.targetIdOf(AuditTargetType.FLEET_POLICY, "policy-1")).thenReturn("policy-1");
        when(targets.find(AuditTargetType.FLEET_POLICY)).thenReturn(List.of());
        when(targetRepository.load(List.of(), "policy-1")).thenReturn(Optional.empty());

        runner.run(namedByTheCall(AuditCall.of(AuditAction.FLEET_POLICY_DELETE, "policy-1")), () -> "deleted");

        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Disk encryption", "org-9", "device-9");
    }

    @Test
    void run_callNamesATenant_recordsTheEventForThatTenant() {
        // setup
        runsTheWork();
        succeeds("added");
        AuditCall call = taggedTicket().withTenantIdOf(_ -> TENANT_ID);

        // execution
        runner.run(call, () -> "added");

        // verifications
        assertThat(recordedEntry().getTenantId()).isEqualTo(TENANT_ID);
    }

    @Test
    void run_updateTurnsAChildActionFieldOn_recordsTheChildEventUnderTheUpdate() {
        runsTheWork();
        succeeds("saved");
        when(recorder.context()).thenReturn(REQUEST_CONTEXT);
        connectionUpdated(connection(false), connection(true).append("name", "Acme Workspace"));

        runner.run(AuditAction.DIRECTORY_CONNECTION_UPDATE, CONNECTION_ID, () -> "saved");

        verify(recorder, times(2)).recordAudited(entryCaptor.capture(), contextCaptor.capture());
        String eventId = declaredContext().parentEventId();
        assertThat(entryCaptor.getAllValues())
                .extracting(AuditEntry::getId, AuditEntry::getAction, AuditEntry::getTargetId,
                        AuditEntry::getTargetName)
                .containsExactly(
                        tuple(eventId, AuditAction.DIRECTORY_CONNECTION_UPDATE, CONNECTION_ID, "Acme Workspace"),
                        tuple(null, AuditAction.DIRECTORY_WRITES_ENABLE, CONNECTION_ID, "Acme Workspace"));
        assertThat(entryCaptor.getAllValues()).extracting(AuditEntry::getChanges).satisfiesExactly(
                parentChanges -> assertThat(parentChanges).isNotEmpty(),
                childChanges -> assertThat(childChanges).isNull());
        assertThat(contextCaptor.getAllValues())
                .containsExactly(REQUEST_CONTEXT, REQUEST_CONTEXT.withParent(eventId));
    }

    @Test
    void run_updateWithTheChildActionFieldAlreadyOn_recordsOnlyTheUpdate() {
        runsTheWork();
        succeeds("saved");
        connectionUpdated(connection(true), connection(true).append("rules", "engineering"));

        runner.run(AuditAction.DIRECTORY_CONNECTION_UPDATE, CONNECTION_ID, () -> "saved");

        assertThat(recordedEntry().getAction()).isEqualTo(AuditAction.DIRECTORY_CONNECTION_UPDATE);
    }

    @Test
    void run_updateTurnsAChildActionFieldOff_recordsOnlyTheUpdate() {
        runsTheWork();
        succeeds("saved");
        connectionUpdated(connection(true), connection(false));

        runner.run(AuditAction.DIRECTORY_CONNECTION_UPDATE, CONNECTION_ID, () -> "saved");

        assertThat(recordedEntry().getAction()).isEqualTo(AuditAction.DIRECTORY_CONNECTION_UPDATE);
    }

    @Test
    void run_refusedUpdateTurnsAChildActionFieldOn_recordsOnlyTheUpdate() {
        runsTheWork();
        when(outcomeResolver.ofResult("locked"))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Connection is locked"));
        connectionUpdated(connection(false), connection(true));

        runner.run(AuditAction.DIRECTORY_CONNECTION_UPDATE, CONNECTION_ID, () -> "locked");

        assertThat(recordedEntry().getAction()).isEqualTo(AuditAction.DIRECTORY_CONNECTION_UPDATE);
    }

    @Test
    void run_updateWhoseReadBeforeFailed_recordsNoChildEvent() {
        runsTheWork();
        succeeds("saved");
        when(writer.targetIdOf(AuditTargetType.DIRECTORY_CONNECTION, CONNECTION_ID)).thenReturn(CONNECTION_ID);
        when(targets.find(AuditTargetType.DIRECTORY_CONNECTION)).thenReturn(CONNECTION_TARGETS);
        Document after = connection(true);
        when(targetRepository.load(CONNECTION_TARGETS, CONNECTION_ID))
                .thenThrow(new DataAccessResourceFailureException("Mongo primary unavailable"))
                .thenReturn(Optional.of(new LoadedTarget(CONNECTION_TARGET, after, null)));

        runner.run(AuditAction.DIRECTORY_CONNECTION_UPDATE, CONNECTION_ID, () -> "saved");

        assertThat(recordedEntry().getAction()).isEqualTo(AuditAction.DIRECTORY_CONNECTION_UPDATE);
        verify(documentConverter, never()).toDocument(after);
    }

    @Test
    void run_createWithTheChildActionFieldOn_recordsTheChildEventToo() {
        runsTheWork();
        succeeds(CONNECTION_ID);
        Document created = storedConnectionWithWritesOn();
        writesFields(created, created);

        runner.run(connectionIdInResult(AuditAction.DIRECTORY_CONNECTION_CREATE), () -> CONNECTION_ID);

        assertThat(recordedEntries()).extracting(AuditEntry::getAction)
                .containsExactly(AuditAction.DIRECTORY_CONNECTION_CREATE, AuditAction.DIRECTORY_WRITES_ENABLE);
    }

    @Test
    void run_otherActionWithTheIdInTheResult_recordsNoChildEvent() {
        runsTheWork();
        succeeds(CONNECTION_ID);
        Document accepted = storedConnectionWithWritesOn();

        runner.run(connectionIdInResult(AuditAction.DIRECTORY_CONSENT_ACCEPT), () -> CONNECTION_ID);

        assertThat(recordedEntry().getAction()).isEqualTo(AuditAction.DIRECTORY_CONSENT_ACCEPT);
        verify(documentConverter, never()).toDocument(accepted);
    }

    @Test
    void run_actionIsItselfTheChildActionOfTheFieldItTurnsOn_recordsItOnce() {
        runsTheWork();
        succeeds("saved");
        connectionUpdated(connection(false), connection(true));

        runner.run(AuditAction.DIRECTORY_WRITES_ENABLE, CONNECTION_ID, () -> "saved");

        assertThat(recordedEntry().getAction()).isEqualTo(AuditAction.DIRECTORY_WRITES_ENABLE);
    }

    @Test
    void run_updateWithAChildEvent_readsTheDetailsOnceForBothEvents() {
        runsTheWork();
        succeeds("saved");
        connectionUpdated(connection(false), connection(true));
        AuditCall call = AuditCall.of(AuditAction.DIRECTORY_CONNECTION_UPDATE, CONNECTION_ID)
                .withDetailsOf(_ -> Map.of("read", ++detailReads));

        runner.run(call, () -> "saved");

        assertThat(recordedEntries()).extracting(AuditEntry::getDetails)
                .containsExactly(Map.of("read", 1), Map.of("read", 1));
    }

    @Test
    void run_anyAction_tracksItsChildrenFromBeforeTheWorkUntilItEnds() {
        runsTheWork();
        succeeds("added");

        runner.run(taggedTicket(), () -> "added");

        String eventId = recordedEntry().getId();
        InOrder order = inOrder(writer, recorder);
        order.verify(writer).trackChildrenOf(eventId);
        order.verify(recorder).runInContext(any(), ArgumentMatchers.<AuditedWork<Object, RuntimeException>>any());
        order.verify(writer).stopTrackingChildrenOf(eventId);
    }

    @Test
    void run_workThrows_stopsTrackingItsChildren() {
        runsTheWork();
        ForbiddenException refusal = refusedByTheResolver();
        AuditedWork<Object, RuntimeException> refused = () -> {
            throw refusal;
        };

        assertThatThrownBy(() -> runner.run(taggedTicket(), refused)).isSameAs(refusal);

        String eventId = recordedEntry().getId();
        verify(writer).stopTrackingChildrenOf(eventId);
    }

    @Test
    void run_sameSensitiveReadOfAnotherItemOfTheTarget_recordsBoth() {
        remembersRecordedReads();
        tenantIdKnown();
        runsTheWork();
        succeeds("signed-url");
        when(recorder.recordAudited(any(), any())).thenReturn(true);

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, Map.of("attachmentId", "a1"), () -> "signed-url");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, Map.of("attachmentId", "a2"), () -> "signed-url");

        assertThat(recordedEntries()).extracting(AuditEntry::getDetails)
                .containsExactly(Map.of("attachmentId", "a1"), Map.of("attachmentId", "a2"));
    }

    @Test
    void run_sameSensitiveReadWithDetailsThatOnlyLookTheSame_recordsBoth() {
        remembersRecordedReads();
        tenantIdKnown();
        runsTheWork();
        succeeds("signed-url");
        when(recorder.recordAudited(any(), any())).thenReturn(true);

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, Map.of("count", 1), () -> "signed-url");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, Map.of("count", "1"), () -> "signed-url");

        verify(recorder, times(2)).recordAudited(any(), any());
    }

    @Test
    void run_sameSensitiveReadWithADetailTheEventDrops_recordsItOnce() {
        remembersRecordedReads();
        tenantIdKnown();
        runsTheWork();
        succeeds("signed-url");
        noChildrenRecorded();
        when(recorder.recordAudited(any(), any())).thenReturn(true);

        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, Map.of("fields", new String[]{"password"}),
                () -> "signed-url");
        runner.run(AuditAction.AGENT_LOG_KEY_VIEW, TENANT_ID, Map.of("fields", new String[]{"password"}),
                () -> "signed-url");

        verify(recorder).recordAudited(any(), any());
    }

    @Test
    void run_changedFieldHoldsAMaskedValueInside_hidesOnlyThatValue() {
        ticketIdKnown();
        runsTheWork();
        succeeds("updated");
        updated(new Document("consents", new Document("CORE", consent("PENDING", "n-1"))),
                new Document("consents", new Document("CORE", consent("GRANTED", "n-2"))
                        .append("AUDIT", List.of(consent("PENDING", "n-3")))));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "updated");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("consents", new AuditChange(
                new Document("CORE", consent("PENDING", "[hidden]")),
                new Document("CORE", consent("GRANTED", "[hidden]"))
                        .append("AUDIT", List.of(consent("PENDING", "[hidden]"))))));
    }

    @Test
    void run_fieldHoldsAKeyThatIsMaskedOnlyInsideAnotherField_storesItsValue() {
        // setup
        ticketIdKnown();
        runsTheWork();
        succeeds("updated");
        Document before = consent("PENDING", "n-1");
        Document after = consent("GRANTED", "n-2");
        updated(new Document("contacts", before), new Document("contacts", after));

        // execution
        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "updated");

        // verifications
        assertThat(recordedEntry().getChanges())
                .containsExactly(Map.entry("contacts", new AuditChange(before, after)));
    }

    @Test
    void run_fieldWithAMaskedValueInsideRemoved_hidesTheOldValue() {
        ticketIdKnown();
        runsTheWork();
        succeeds("updated");
        updated(new Document("consents", consent("PENDING", "n-1")), new Document());

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "updated");

        assertThat(recordedEntry().getChanges()).containsExactly(
                Map.entry("consents", new AuditChange(consent("PENDING", "[hidden]"), null)));
    }

    @Test
    void run_onlyAMaskedValueInsideAFieldChanged_storesTheFieldAsChanged() {
        ticketIdKnown();
        runsTheWork();
        succeeds("updated");
        updated(new Document("consents", new Document("CORE", consent("PENDING", "n-1"))),
                new Document("consents", new Document("CORE", consent("PENDING", "n-2"))));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "updated");

        assertThat(recordedEntry().getChanges())
                .containsExactly(Map.entry("consents", new AuditChange("[changed]", "[changed]")));
    }

    @Test
    void run_sameSensitiveReadOfTwoTargetTypesWithOneId_recordsBoth() {
        remembersRecordedReads();
        runsTheWork();
        succeeds("output");
        when(recorder.recordAudited(any(), any())).thenReturn(true);
        when(writer.targetIdOf(any(), eq("run-1"))).thenReturn("run-1");

        runner.run(AuditAction.SCRIPT_OUTPUT_VIEW, AuditTargetType.EXECUTION, "run-1", Map.of(), () -> "output");
        runner.run(AuditAction.SCRIPT_OUTPUT_VIEW, AuditTargetType.SCRIPT_SCHEDULE, "run-1", Map.of(), () -> "output");

        assertThat(recordedEntries()).extracting(AuditEntry::getTargetType)
                .containsExactly(AuditTargetType.EXECUTION, AuditTargetType.SCRIPT_SCHEDULE);
    }

    @Test
    void run_saveLostToAnotherWriter_recordsTheFailureWithoutTheOtherWritersChanges() {
        OptimisticLockingFailureException conflict = new OptimisticLockingFailureException("version 3 is stale");

        assertThat(entryOfAFailedUpdate(conflict))
                .extracting(AuditEntry::getTargetName, AuditEntry::getChanges)
                .containsExactly("Printer offline, edited", null);
        verify(documentConverter, never()).toDocument(any());
    }

    @Test
    void run_saveLostToAnotherWriterInsideAnotherFailure_recordsTheFailureWithoutChanges() {
        IllegalStateException failure = new IllegalStateException("Retries used up",
                new OptimisticLockingFailureException("version 3 is stale"));

        assertThat(entryOfAFailedUpdate(failure).getChanges()).isNull();
        verify(documentConverter, never()).toDocument(any());
    }

    @Test
    void run_amountSavedWithAnotherScale_recordsNothing() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("budget", new Decimal128(new BigDecimal("50"))),
                new Document("budget", new Decimal128(new BigDecimal("50.00"))));
        noChildrenRecorded();

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_amountInsideANestedValueSavedWithAnotherScale_recordsNothing() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("plan", new Document("prices", List.of(new Decimal128(new BigDecimal("299"))))),
                new Document("plan", new Document("prices", List.of(new Decimal128(new BigDecimal("299.00"))))));
        noChildrenRecorded();

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_amountInsideANestedValueChanged_recordsTheWholeValueBeforeAndAfter() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        Document before = new Document("prices", List.of(new Decimal128(new BigDecimal("299"))));
        Document after = new Document("prices", List.of(new Decimal128(new BigDecimal("349"))));
        updated(new Document("plan", before), new Document("plan", after));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("plan", new AuditChange(before, after)));
    }

    @Test
    void run_listInsideAValueGotLonger_recordsTheChange() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("tags", List.of("vip")), new Document("tags", List.of("vip", "urgent")));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry().getChanges())
                .containsExactly(Map.entry("tags", new AuditChange(List.of("vip"), List.of("vip", "urgent"))));
    }

    @Test
    void run_amountChanged_recordsTheChange() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        Decimal128 before = new Decimal128(new BigDecimal("50"));
        Decimal128 after = new Decimal128(new BigDecimal("60"));
        updated(new Document("budget", before), new Document("budget", after));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("budget", new AuditChange(before, after)));
    }

    @ParameterizedTest
    @MethodSource("emptyValues")
    void run_fieldSavedEmptyWhereItWasMissing_recordsNothing(Object empty) {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document(), new Document("notes", empty));
        noChildrenRecorded();

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_valueInsideAFieldGainedAnEmptyKey_recordsNothing() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("contact", new Document("name", "Ann")),
                new Document("contact", new Document("name", "Ann").append("phones", List.of())));
        noChildrenRecorded();

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_valueInsideAFieldGainedAKey_recordsTheChange() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        Document before = new Document("name", "Ann");
        Document after = new Document("name", "Ann").append("phone", "555-0100");
        updated(new Document("contact", before), new Document("contact", after));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("contact", new AuditChange(before, after)));
    }

    @Test
    void run_valueInsideAFieldLostAKey_recordsTheChange() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        Document before = new Document("name", "Ann").append("phone", "555-0100");
        Document after = new Document("name", "Ann");
        updated(new Document("contact", before), new Document("contact", after));

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("contact", new AuditChange(before, after)));
    }

    @Test
    void run_callRecordsUnchangedAndTheRecordDidNotChange_recordsTheEvent() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("statusKind", "OPEN"), new Document("statusKind", "OPEN"));
        noChildrenRecorded();
        AuditCall call = AuditCall.of(AuditAction.TICKET_UPDATE, TICKET_ID).withStoreIfUnchanged(_ -> true);

        runner.run(call, () -> "saved");

        assertThat(recordedEntry()).extracting(AuditEntry::getAction, AuditEntry::getChanges)
                .containsExactly(AuditAction.TICKET_UPDATE, null);
    }

    @Test
    void run_changesComeWithTheResult_recordsThoseChanges() {
        runsTheWork();
        succeeds("saved");

        runner.run(settingsSaved(Map.of("enabled", new AuditChange(true, false))), () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("enabled", new AuditChange(true, false)));
    }

    @Test
    void run_changesThatComeWithTheResultAreEmpty_recordsNothing() {
        runsTheWork();
        succeeds("saved");
        noChildrenRecorded();

        runner.run(settingsSaved(Map.of()), () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_callOwnsCustomerAndDevice_takesThemFromTheCallNotFromTheStoredRecord() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        updated(new Document("statusKind", "OPEN"), new Document("statusKind", "ARCHIVED"));
        AuditCall call = namedByTheCall(AuditCall.of(AuditAction.TICKET_UPDATE, TICKET_ID))
                .withIgnoresTargetOrganizationAndDevice(true);

        runner.run(call, () -> "saved");

        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Printer offline, edited", "org-9", "device-9");
    }

    @Test
    void run_copyAfterTheCallLacksNameCustomerAndDevice_takesThemFromTheCopyBefore() {
        ticketIdKnown();
        runsTheWork();
        succeeds("saved");
        Ticket before = ticket("Printer offline", "org-1", "device-1");
        Ticket after = ticket(null, null, null);
        stored(before, after);
        writesFields(before, new Document("title", "Printer offline"));
        writesFields(after, new Document());

        runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> "saved");

        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Printer offline", "org-1", "device-1");
    }

    @Test
    void run_workThrowsAfterClearingNameCustomerAndDevice_takesThemFromTheCopyBefore() {
        ticketIdKnown();
        runsTheWork();
        stored(ticket("Printer offline", "org-1", "device-1"), ticket(null, null, null));
        ForbiddenException refusal = refusedByTheResolver();

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> {
            throw refusal;
        })).isSameAs(refusal);

        assertThat(recordedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Printer offline", "org-1", "device-1");
    }

    @Test
    void run_fieldWithItsOwnWayToBeShownChanged_storesBothValuesAsShown() {
        runsTheWork();
        succeeds("saved");
        hookSaved(HOOK, hook("https://chat.example/secret-1111"), hook("https://chat.example/secret-2222"));

        runner.run(AuditAction.WEBHOOK_ENDPOINT_UPDATE, HOOK_ID, () -> "saved");

        assertThat(recordedEntry().getChanges())
                .containsExactly(Map.entry("url", new AuditChange("…1111", "…2222")));
    }

    @Test
    void run_changedFieldIsShownTheSameBeforeAndAfter_storesItAsChanged() {
        runsTheWork();
        succeeds("saved");
        hookSaved(HOOK, hook("https://chat.example/one-1111"), hook("https://chat.example/two-1111"));

        runner.run(AuditAction.WEBHOOK_ENDPOINT_UPDATE, HOOK_ID, () -> "saved");

        assertThat(recordedEntry().getChanges())
                .containsExactly(Map.entry("url", new AuditChange("[changed]", "[changed]")));
    }

    @Test
    void run_fieldWithItsOwnWayToBeShownWasNotSetBefore_storesTheOldValueAsNull() {
        runsTheWork();
        succeeds("saved");
        hookSaved(HOOK, new Document("name", "hook"), hook("https://chat.example/secret-2222").append("name", "hook"));

        runner.run(AuditAction.WEBHOOK_ENDPOINT_UPDATE, HOOK_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("url", new AuditChange(null, "…2222")));
    }

    @Test
    void run_recordCreatedByItsFirstSave_storesTheSetFieldsAsChangedFromNothing() {
        runsTheWork();
        succeeds("saved");
        hookSaved(HOOK.withCreatedByFirstSave(true), null, new Document("maxAttempts", 5).append("enabled", null));

        runner.run(AuditAction.WEBHOOK_ENDPOINT_UPDATE, HOOK_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).containsExactly(Map.entry("maxAttempts", new AuditChange(null, 5)));
    }

    @Test
    void run_recordCreatedByItsFirstSaveWithNothingSet_recordsNothing() {
        runsTheWork();
        succeeds("saved");
        hookSaved(HOOK.withCreatedByFirstSave(true), null, new Document("_id", HOOK_ID).append("updatedAt", "10:00"));
        noChildrenRecorded();

        runner.run(AuditAction.WEBHOOK_ENDPOINT_UPDATE, HOOK_ID, () -> "saved");

        verify(recorder, never()).recordAudited(any(), any());
    }

    @Test
    void run_recordMissingBeforeAndNotCreatedByASave_recordsTheEventWithoutChanges() {
        runsTheWork();
        succeeds("saved");
        hookStored(HOOK, null, new Document("maxAttempts", 5));

        runner.run(AuditAction.WEBHOOK_ENDPOINT_UPDATE, HOOK_ID, () -> "saved");

        assertThat(recordedEntry().getChanges()).isNull();
    }

    @Test
    void runOrRecover_failureRecoveredFrom_returnsTheRecoveredResultAndStoresNoFailure() {
        IllegalStateException lost = new IllegalStateException("lost the race");
        failsWith(lost);

        String result = runner.runOrRecover(() -> taggingFailsWith(lost), failure -> Optional.of("repeat of " + failure.getMessage()));

        assertThat(result).isEqualTo("repeat of lost the race");
        verify(recorder, never()).recordAudited(any(), any());
        assertThat(runner.alreadyRecorded(lost)).isFalse();
    }

    @Test
    void runOrRecover_failureNotRecoveredFrom_storesItOnceAndThrowsIt() {
        IllegalStateException lost = new IllegalStateException("lost the race");
        failsWith(lost);
        when(recorder.recordAudited(any(), any())).thenReturn(true);

        assertThatThrownBy(() -> runner.runOrRecover(() -> taggingFailsWith(lost), _ -> Optional.empty())).isSameAs(lost);

        assertThat(recordedEntry())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::getTargetId)
                .containsExactly(AuditAction.TICKET_TAG_ADD, AuditOutcome.FAILURE, "Something went wrong", TICKET_ID);
        assertThat(runner.alreadyRecorded(lost)).isTrue();
    }

    @Test
    void runOrRecover_recoveryItselfThrows_storesTheFirstFailure() {
        IllegalStateException lost = new IllegalStateException("lost the race");
        IllegalArgumentException broken = new IllegalArgumentException("recovery broke");
        failsWith(lost);

        assertThatThrownBy(() -> runner.runOrRecover(() -> taggingFailsWith(lost), _ -> {
            throw broken;
        })).isSameAs(broken);

        assertThat(recordedEntry()).extracting(AuditEntry::getAction, AuditEntry::getOutcome)
                .containsExactly(AuditAction.TICKET_TAG_ADD, AuditOutcome.FAILURE);
    }

    @Test
    void runOrRecover_workSucceeds_storesItsEventAndDoesNotRecover() {
        ticketIdKnown();
        runsTheWork();
        succeeds("tagged");

        String result = runner.runOrRecover(() -> runner.run(taggedTicket(), () -> "tagged"), _ -> Optional.of("repeat"));

        assertThat(result).isEqualTo("tagged");
        assertThat(recordedEntry().getOutcome()).isEqualTo(AuditOutcome.SUCCESS);
    }

    @Test
    void runOrRecover_workSwallowedAFailure_storesThatFailure() {
        IllegalStateException swallowed = new IllegalStateException("not fatal");
        failsWith(swallowed);

        String result = runner.runOrRecover(() -> {
            try {
                return taggingFailsWith(swallowed);
            } catch (IllegalStateException _) {
                return "went on";
            }
        }, _ -> Optional.of("repeat"));

        assertThat(result).isEqualTo("went on");
        assertThat(recordedEntry().getOutcome()).isEqualTo(AuditOutcome.FAILURE);
    }

    @Test
    void run_failureAfterARecoveredOne_isStoredAsUsual() {
        IllegalStateException lost = new IllegalStateException("lost the race");
        failsWith(lost);
        runner.runOrRecover(() -> taggingFailsWith(lost), _ -> Optional.of("repeat"));

        assertThatThrownBy(() -> taggingFailsWith(lost)).isSameAs(lost);

        assertThat(recordedEntry().getOutcome()).isEqualTo(AuditOutcome.FAILURE);
    }

    private void failsWith(RuntimeException failure) {
        ticketIdKnown();
        runsTheWork();
        when(outcomeResolver.ofFailure(failure))
                .thenReturn(new ActionOutcome(AuditOutcome.FAILURE, "Something went wrong"));
    }

    private String taggingFailsWith(RuntimeException failure) {
        return runner.run(taggedTicket(), () -> {
            throw failure;
        });
    }

    private void hookSaved(AuditTarget<Document> target, Document before, Document after) {
        hookStored(target, before, after);
        if (before != null) {
            writesFields(before, before);
        }
        writesFields(after, after);
    }

    private void hookStored(AuditTarget<Document> target, Document before, Document after) {
        List<AuditTarget<?>> hooks = List.of(target);
        when(writer.targetIdOf(AuditTargetType.WEBHOOK_ENDPOINT, HOOK_ID)).thenReturn(HOOK_ID);
        when(targets.find(AuditTargetType.WEBHOOK_ENDPOINT)).thenReturn(hooks);
        when(targetRepository.load(hooks, HOOK_ID)).thenReturn(
                Optional.ofNullable(before).map(found -> new LoadedTarget(target, found, null)),
                Optional.of(new LoadedTarget(target, after, null)));
    }

    private static Document hook(String url) {
        return new Document("url", url);
    }

    private static Stream<Object> emptyValues() {
        return Stream.of("", List.of(), new Document());
    }

    private static AuditCall settingsSaved(Map<String, AuditChange> changes) {
        return AuditCall.of(AuditAction.NOTIFICATION_SETTINGS_UPDATE, "user-1")
                .withCompare(false)
                .withChangesOf(_ -> changes);
    }

    private AuditEntry entryOfAFailedUpdate(RuntimeException failure) {
        ticketIdKnown();
        runsTheWork();
        stored(ticket("Printer offline", "org-1", "device-1"), ticket("Printer offline, edited", "org-1", "device-1"));
        when(outcomeResolver.ofFailure(failure))
                .thenReturn(new ActionOutcome(AuditOutcome.FAILURE, failure.getClass().getSimpleName()));

        assertThatThrownBy(() -> runner.run(AuditAction.TICKET_UPDATE, TICKET_ID, () -> {
            throw failure;
        })).isSameAs(failure);

        return recordedEntry();
    }

    private void noChildrenRecorded() {
        when(writer.stopTrackingChildrenOf(any())).thenReturn(false);
    }

    private void ticketIdKnown() {
        when(writer.targetIdOf(AuditTargetType.TICKET, TICKET_ID)).thenReturn(TICKET_ID);
    }

    private void tenantIdKnown() {
        when(writer.targetIdOf(AuditTargetType.TENANT, TENANT_ID)).thenReturn(TENANT_ID);
    }

    private void runsTheWork() {
        when(recorder.runInContext(any(), ArgumentMatchers.<AuditedWork<Object, RuntimeException>>any()))
                .thenAnswer(invocation -> invocation.<AuditedWork<Object, RuntimeException>>getArgument(1).run());
    }

    private void succeeds(Object result) {
        when(outcomeResolver.ofResult(result)).thenReturn(SUCCEEDED);
    }

    private ForbiddenException refusedByTheResolver() {
        ForbiddenException refusal = new ForbiddenException("Only admins can archive tickets");
        when(outcomeResolver.ofFailure(refusal))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Only admins can archive tickets"));
        return refusal;
    }

    private void remembersRecordedReads() {
        Set<String> recordedReads = new HashSet<>();
        lenient().doAnswer(invocation -> recordedReads.add(invocation.getArgument(0)))
                .when(recorder).markReadRecorded(any());
        lenient().when(recorder.isReadRecorded(any()))
                .thenAnswer(invocation -> recordedReads.contains(invocation.<String>getArgument(0)));
    }

    private void stored(Ticket ticket) {
        when(targets.find(AuditTargetType.TICKET)).thenReturn(TICKET_TARGETS);
        when(targetRepository.load(TICKET_TARGETS, TICKET_ID)).thenReturn(loaded(ticket));
    }

    private void stored(Ticket before, Ticket after) {
        when(targets.find(AuditTargetType.TICKET)).thenReturn(TICKET_TARGETS);
        when(targetRepository.load(TICKET_TARGETS, TICKET_ID)).thenReturn(loaded(before), loaded(after));
    }

    private void updated(Document beforeFields, Document afterFields) {
        Ticket before = ticket("Printer offline", "org-1", "device-1");
        Ticket after = ticket("Printer offline, edited", "org-1", "device-1");
        stored(before, after);
        writesFields(before, beforeFields);
        writesFields(after, afterFields);
        when(documentConverter.versionFieldOf(after)).thenReturn("version");
    }

    private void writesFields(Object document, Document fields) {
        when(documentConverter.toDocument(document)).thenReturn(fields);
    }

    private Document storedConnectionWithWritesOn() {
        Document connection = connection(true);
        when(targets.find(AuditTargetType.DIRECTORY_CONNECTION)).thenReturn(CONNECTION_TARGETS);
        when(targetRepository.load(CONNECTION_TARGETS, CONNECTION_ID))
                .thenReturn(Optional.of(new LoadedTarget(CONNECTION_TARGET, connection, null)));
        return connection;
    }

    private void connectionUpdated(Document before, Document after) {
        when(writer.targetIdOf(AuditTargetType.DIRECTORY_CONNECTION, CONNECTION_ID)).thenReturn(CONNECTION_ID);
        when(targets.find(AuditTargetType.DIRECTORY_CONNECTION)).thenReturn(CONNECTION_TARGETS);
        when(targetRepository.load(CONNECTION_TARGETS, CONNECTION_ID)).thenReturn(
                Optional.of(new LoadedTarget(CONNECTION_TARGET, before, null)),
                Optional.of(new LoadedTarget(CONNECTION_TARGET, after, null)));
        writesFields(before, before);
        writesFields(after, after);
    }

    private AuditEntry recordedEntry() {
        verify(recorder).recordAudited(entryCaptor.capture(), any());
        return entryCaptor.getValue();
    }

    private List<AuditEntry> recordedEntries() {
        verify(recorder, times(2)).recordAudited(entryCaptor.capture(), any());
        return entryCaptor.getAllValues();
    }

    private void verifyTheTargetWasReadOnceAfterTheWork(String targetId) {
        verify(targetRepository).load(any(), any());
        InOrder order = inOrder(recorder, targetRepository);
        order.verify(recorder).runInContext(any(), ArgumentMatchers.<AuditedWork<Object, RuntimeException>>any());
        order.verify(targetRepository).load(TICKET_TARGETS, targetId);
    }

    private AuditContext declaredContext() {
        verify(recorder).runInContext(declaredCaptor.capture(), ArgumentMatchers.<AuditedWork<Object, RuntimeException>>any());
        return declaredCaptor.getValue();
    }

    private static AuditCall taggedTicket() {
        return AuditCall.of(AuditAction.TICKET_TAG_ADD, AuditTargetType.TICKET, TICKET_ID, Map.of())
                .withCompare(false);
    }

    private static AuditCall repeatsOncePerClient() {
        return taggedTicket().withRepeatKey("203.0.113.1");
    }

    private static AuditCall namedByTheCall(AuditCall call) {
        return call.withTargetNameOf(_ -> "Disk encryption")
                .withOrganizationIdOf(_ -> "org-9")
                .withDeviceIdOf(_ -> "device-9");
    }

    private static AuditCall ticketIdInResult() {
        return AuditCall.of(AuditAction.TICKET_CREATE, AuditTargetType.TICKET, null, Map.of())
                .withTargetIdOf(String.class::cast)
                .withTargetIdInResult(true);
    }

    private static AuditCall connectionIdInResult(AuditAction action) {
        return AuditCall.of(action, AuditTargetType.DIRECTORY_CONNECTION, null, Map.of())
                .withTargetIdOf(String.class::cast)
                .withTargetIdInResult(true);
    }

    private static Optional<LoadedTarget> loaded(Ticket ticket) {
        return Optional.ofNullable(ticket).map(found -> new LoadedTarget(TICKET_TARGET, found, null));
    }

    private static Ticket ticket(String title, String organizationId, String deviceId) {
        Ticket ticket = new Ticket();
        ticket.setTitle(title);
        ticket.setOrganizationId(organizationId);
        ticket.setDeviceId(deviceId);
        return ticket;
    }

    private static Document consent(String status, String nonce) {
        return new Document("status", status).append("nonce", nonce);
    }

    private static Document connection(boolean writesEnabled) {
        return new Document("name", "Acme Google").append("writesEnabled", writesEnabled);
    }
}
