package com.openframe.data.repository.delivery.impl;

import com.openframe.data.repository.delivery.PayloadReplacement;
import com.mongodb.ReadPreference;
import com.mongodb.client.result.UpdateResult;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.repository.delivery.RerunPublication;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomMachineDeliveryRepositoryImplTest {

    private static final String ID = "TOOL_INSTALLATION:fleetmdm-agent:mach-42";
    private static final String MACHINE_ID = "mach-42";
    private static final String OTHER_MACHINE_ID = "mach-43";
    private static final String TENANT_ID = "tenant-1";
    private static final int LIMIT = 500;
    private static final int ATTEMPTS = 1;
    private static final String DISPATCH_ID = "d-1";
    private static final String NEXT_DISPATCH_ID = "d-2";
    private static final long WINDOW_SECONDS = 7_200L;
    private static final String NEXT_PAYLOAD_ID = "tenant-1:TOOL_INSTALLATION:def";
    private static final String ERROR = "download failed";
    private static final String PAYLOAD_JSON = "{\"value\":\"fleetmdm-agent\"}";

    @Mock private TenantAwareMongoTemplate mongoTemplate;
    @Mock private MongoConverter converter;

    @Captor private ArgumentCaptor<Query> queryCaptor;
    @Captor private ArgumentCaptor<Update> updateCaptor;

    private CustomMachineDeliveryRepositoryImpl repository;

    private Instant now;

    @BeforeEach
    void setUp() {
        now = Instant.now();
        repository = new CustomMachineDeliveryRepositoryImpl(mongoTemplate);
    }

    @Test
    void findDue_statusAndDeadline_readsPrimaryOldestFirstWithLimit() {
        // setup
        when(mongoTemplate.find(queryCaptor.capture(), eq(MachineDelivery.class))).thenReturn(List.of());

        // execution
        repository.findDue(DeliveryStatus.PENDING, now, LIMIT);

        // verifications
        Query query = queryCaptor.getValue();
        assertThat(query.getReadPreference()).isEqualTo(ReadPreference.primary());
        assertThat(query.getLimit()).isEqualTo(LIMIT);
        assertThat(query.getQueryObject().toString()).contains("PENDING").contains("$lt");
        assertThat(query.getSortObject().toString()).contains("dueAt");
    }

    @Test
    void findDueMachineIds_statusAndDeadline_distinctMachinesOfTheDueRowsFromAnyNode() {
        // setup
        when(mongoTemplate.findDistinct(queryCaptor.capture(), eq("machineId"), eq(MachineDelivery.class), eq(String.class)))
                .thenReturn(List.of(MACHINE_ID, OTHER_MACHINE_ID));

        // execution
        Set<String> machineIds = repository.findDueMachineIds(DeliveryStatus.PENDING, now);

        // verifications
        Query query = queryCaptor.getValue();
        assertThat(machineIds).containsExactlyInAnyOrder(MACHINE_ID, OTHER_MACHINE_ID);
        assertThat(query.getReadPreference()).isNull();
        assertThat(query.getQueryObject().toString()).contains("PENDING").contains("$lt").doesNotContain("machineId");
    }

    @Test
    void findDueOfMachines_withLimit_readsPrimaryOldestFirstAmongTheMachinesWithoutTheExceptedTypes() {
        // setup
        when(mongoTemplate.find(queryCaptor.capture(), eq(MachineDelivery.class))).thenReturn(List.of());

        // execution
        repository.findDueOfMachines(DeliveryStatus.PENDING, Set.of(DeliveryType.REMOTE_ACCESS_REQUEST), Set.of(MACHINE_ID), now, LIMIT);

        // verifications
        Query query = queryCaptor.getValue();
        assertThat(query.getReadPreference()).isEqualTo(ReadPreference.primary());
        assertThat(query.getLimit()).isEqualTo(LIMIT);
        assertThat(query.getQueryObject().toString())
                .contains("PENDING")
                .contains("$nin")
                .contains("REMOTE_ACCESS_REQUEST")
                .contains("machineId")
                .contains(MACHINE_ID)
                .contains("$lt");
        assertThat(query.getSortObject().toString()).contains("dueAt");
    }

    @Test
    void findDueOfMachines_withoutLimit_everyDueRowOfTheMachinesOldestFirstFromThePrimary() {
        // setup
        when(mongoTemplate.find(queryCaptor.capture(), eq(MachineDelivery.class))).thenReturn(List.of());

        // execution
        repository.findDueOfMachines(DeliveryStatus.PENDING, Set.of(), List.of(MACHINE_ID, OTHER_MACHINE_ID), now);

        // verifications
        Query query = queryCaptor.getValue();
        assertThat(query.getReadPreference()).isEqualTo(ReadPreference.primary());
        assertThat(query.getLimit()).isZero();
        assertThat(query.getQueryObject().toString()).contains("PENDING").contains(MACHINE_ID).contains(OTHER_MACHINE_ID);
        assertThat(query.getSortObject().toString()).contains("dueAt");
    }

    @Test
    void upsertPending_row_setsEveryFieldAndTenantWithinScopedUpsert() {
        // setup
        MachineDelivery delivery = MachineDelivery.builder().id(ID).machineId(MACHINE_ID).build();
        when(mongoTemplate.getConverter()).thenReturn(converter);
        when(mongoTemplate.tenantId()).thenReturn(TENANT_ID);

        // execution
        repository.upsertPending(delivery);

        // verifications
        verify(mongoTemplate).upsert(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class));
        assertThat(queryCaptor.getValue().getQueryObject().toString()).contains(ID).contains("$or").contains("sequence");
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("$set")
                .contains("tenantId=" + TENANT_ID)
                .contains("$unset")
                .contains("payloadJson");
    }

    @Test
    void upsertPending_rowHeldByANewerDispatch_duplicateKeyThenNoRowMatchesFalse() {
        // setup
        MachineDelivery delivery = MachineDelivery.builder().id(ID).machineId(MACHINE_ID).sequence(42).build();
        when(mongoTemplate.getConverter()).thenReturn(converter);
        when(mongoTemplate.tenantId()).thenReturn(TENANT_ID);
        when(mongoTemplate.upsert(any(Query.class), any(Update.class), eq(MachineDelivery.class)))
                .thenThrow(new DuplicateKeyException("E11000"));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(MachineDelivery.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));

        // execution
        boolean taken = repository.upsertPending(delivery);

        // verifications
        assertThat(taken).isFalse();
    }

    @Test
    void upsertPending_olderRowInsertedByAnotherPodMeanwhile_duplicateKeyThenUpdateMatchesTrue() {
        // setup
        MachineDelivery delivery = MachineDelivery.builder().id(ID).machineId(MACHINE_ID).sequence(42).build();
        when(mongoTemplate.getConverter()).thenReturn(converter);
        when(mongoTemplate.tenantId()).thenReturn(TENANT_ID);
        when(mongoTemplate.upsert(any(Query.class), any(Update.class), eq(MachineDelivery.class)))
                .thenThrow(new DuplicateKeyException("E11000"));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(MachineDelivery.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        // execution
        boolean taken = repository.upsertPending(delivery);

        // verifications
        assertThat(taken).isTrue();
    }

    @Test
    void upsertPending_rowClosedByPreviousDispatch_closingFieldsUnset() {
        // setup
        MachineDelivery delivery = MachineDelivery.builder().id(ID).machineId(MACHINE_ID).build();
        when(mongoTemplate.getConverter()).thenReturn(converter);
        when(mongoTemplate.tenantId()).thenReturn(TENANT_ID);

        // execution
        repository.upsertPending(delivery);

        // verifications
        verify(mongoTemplate).upsert(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class));
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("$unset")
                .contains("ackedAt")
                .contains("finishedAt")
                .contains("failure")
                .contains("error");
    }

    @Test
    void upsertPending_newOrderWithoutAnEvent_eventsOfThePreviousOrderUnset() {
        // setup
        MachineDelivery delivery = MachineDelivery.builder().id(ID).machineId(MACHINE_ID).build();
        stubConverterAndTenant();

        // execution
        repository.upsertPending(delivery);

        // verifications
        assertThat(unsetFieldsOfTheUpsert()).containsKeys("parentEventId", "rootEventId");
    }

    @Test
    void upsertPending_newOrderUnderAnEvent_itsEventsKept() {
        // setup
        MachineDelivery delivery = MachineDelivery.builder()
                .id(ID)
                .machineId(MACHINE_ID)
                .parentEventId("event-parent")
                .rootEventId("event-root")
                .build();
        stubConverterAndTenant();

        // execution
        repository.upsertPending(delivery);

        // verifications
        assertThat(unsetFieldsOfTheUpsert()).doesNotContainKeys("parentEventId", "rootEventId");
    }

    @Test
    void markRepublished_sameDispatchAndAttemptStillPending_attemptCountedAndTrue() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);

        // execution
        boolean republished = repository.markRepublished(ID, DeliveryStatus.UNACKED, now, ATTEMPTS, now);

        // verifications
        assertThat(republished).isTrue();
        assertThat(queryCaptor.getValue().getQueryObject().toString())
                .contains(ID)
                .contains("PENDING")
                .contains("dispatchedAt")
                .contains("attempts=" + ATTEMPTS)
                .doesNotContain("ACKED");
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("$inc")
                .contains("dueAt");
    }

    @Test
    void markRepublished_rowMovedOn_false() {
        // setup
        UpdateResult noRow = UpdateResult.acknowledged(0, 0L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(noRow);

        // execution
        boolean republished = repository.markRepublished(ID, DeliveryStatus.UNACKED, now, ATTEMPTS, now);

        // verifications
        assertThat(republished).isFalse();
    }

    @Test
    void markAcked_unackedRowOfThisDispatch_ackedAndTrue() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);

        // execution
        boolean acked = repository.markAcked(ID, DISPATCH_ID, DeliveryStatus.UNACKED, now, now);

        // verifications
        assertThat(acked).isTrue();
        assertThat(queryCaptor.getValue().getQueryObject().toString())
                .contains(ID)
                .contains("PENDING")
                .contains("dispatchId=" + DISPATCH_ID);
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("ACKED")
                .contains("ackedAt")
                .contains("dueAt");
    }

    @Test
    void postponeAfterError_pendingRow_errorCountedAndDueMoved() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);

        // execution
        boolean postponed = repository.postponeAfterError(ID, DeliveryStatus.UNACKED, now, now);

        // verifications
        assertThat(postponed).isTrue();
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("errors=1")
                .contains("dueAt");
    }

    @Test
    void markFailed_openRowSameDispatch_failureAndExpiryWrittenPayloadDropped() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);

        // execution
        boolean failed = repository.markFailed(ID, DeliveryStatus.OPEN, now, DeliveryFailure.TIMEOUT, now, now);

        // verifications
        assertThat(failed).isTrue();
        assertThat(queryCaptor.getValue().getQueryObject().toString())
                .contains("PENDING")
                .contains("ACKED")
                .contains("dispatchedAt");
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("FAILED")
                .contains("TIMEOUT")
                .contains("expiresAt")
                .contains("$unset")
                .contains("payloadJson");
    }

    @Test
    void markFailed_openRowOfThisDispatch_agentErrorWrittenPayloadDropped() {
        // setup
        MachineDelivery failedRow = MachineDelivery.builder().id(ID).build();
        when(mongoTemplate.findAndModify(queryCaptor.capture(), updateCaptor.capture(),
                any(FindAndModifyOptions.class), eq(MachineDelivery.class))).thenReturn(failedRow);

        // execution
        Optional<MachineDelivery> failed = repository.markFailed(ID, DISPATCH_ID, DeliveryStatus.OPEN, DeliveryFailure.AGENT_ERROR, ERROR, now, now);

        // verifications
        assertThat(failed).containsSame(failedRow);
        assertThat(queryCaptor.getValue().getQueryObject().toString())
                .contains(ID)
                .contains("dispatchId=" + DISPATCH_ID)
                .contains("PENDING")
                .contains("ACKED")
                .contains("$or")
                .contains("attempts");
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("FAILED")
                .contains("AGENT_ERROR")
                .contains("error=" + ERROR)
                .contains("$unset");
    }

    @Test
    void scheduleRerun_firstRunSameDispatch_rowBackToPendingWithTheRunCounted() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);

        // execution
        boolean scheduled = repository.scheduleRerun(ID, DeliveryStatus.UNACKED, now, 0, now);

        // verifications
        assertThat(scheduled).isTrue();
        assertThat(queryCaptor.getValue().getQueryObject().toString())
                .contains(ID)
                .contains("dispatchedAt")
                .contains("reruns")
                .contains("$not");
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("PENDING")
                .contains("attempts=0")
                .contains("$inc")
                .contains("reruns=1")
                .contains("$unset")
                .contains("failure");
    }

    @Test
    void scheduleRerun_laterRun_matchesOnlyTheRunTheCallerRead() {
        // setup
        UpdateResult noRow = UpdateResult.acknowledged(0, 0L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(noRow);

        // execution
        boolean scheduled = repository.scheduleRerun(ID, DeliveryStatus.UNACKED, now, 2, now);

        // verifications
        assertThat(scheduled).isFalse();
        assertThat(queryCaptor.getValue().getQueryObject().toString()).contains("reruns=2");
    }

    @Test
    void scheduleRerun_byDispatch_onlyADispatchTheAgentHad() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);

        // execution
        boolean scheduled = repository.scheduleRerun(ID, DISPATCH_ID, DeliveryStatus.OPEN, 1, now);

        // verifications
        assertThat(scheduled).isTrue();
        assertThat(queryCaptor.getValue().getQueryObject().toString())
                .contains("dispatchId=" + DISPATCH_ID)
                .contains("$or")
                .contains("attempts")
                .contains("reruns=1");
        assertThat(updateCaptor.getValue().getUpdateObject().toString()).contains("PENDING");
    }

    @Test
    void markRerunPublished_scheduledRunNotYetPublished_newDispatchWrittenAsFirstAttempt() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);
        RerunPublication publication = RerunPublication.builder()
                .id(ID)
                .from(DeliveryStatus.UNACKED)
                .dispatchedAt(now)
                .dispatchId(DISPATCH_ID)
                .publishedAt(now)
                .dueAt(now)
                .build();

        // execution
        boolean published = repository.markRerunPublished(publication);

        // verifications
        assertThat(published).isTrue();
        assertThat(queryCaptor.getValue().getQueryObject().toString())
                .contains(ID)
                .contains("PENDING")
                .contains("dispatchedAt")
                .contains("attempts=0");
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("dispatchId=" + DISPATCH_ID)
                .contains("attempts=1")
                .doesNotContain("payloadJson")
                .contains("dueAt");
    }
    @Test
    void replacePayload_unackedRowOfThatDispatch_newBodyAndDispatchDueAtOnce() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);
        PayloadReplacement replacement = PayloadReplacement.builder()
                .id(ID)
                .from(DeliveryStatus.UNACKED)
                .dispatchId(DISPATCH_ID)
                .payloadId(NEXT_PAYLOAD_ID)
                .nextDispatchId(NEXT_DISPATCH_ID)
                .dueAt(now)
                .build();

        // execution
        boolean replaced = repository.replacePayload(replacement);

        // verifications
        assertThat(replaced).isTrue();
        assertThat(queryCaptor.getValue().getQueryObject().toString())
                .contains(ID)
                .contains("PENDING")
                .contains("dispatchId=" + DISPATCH_ID);
        String update = updateCaptor.getValue().getUpdateObject().toString();
        assertThat(update)
                .contains("payloadId=" + NEXT_PAYLOAD_ID)
                .contains("dispatchId=" + NEXT_DISPATCH_ID)
                .contains("dueAt")
                .contains("$unset")
                .contains("payloadJson");
    }
    @Test
    void replacePayload_withTheCallersRule_ruleWrittenWithTheBody() {
        // setup
        UpdateResult oneRow = UpdateResult.acknowledged(1, 1L, null);
        when(mongoTemplate.updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(MachineDelivery.class))).thenReturn(oneRow);
        PayloadReplacement replacement = PayloadReplacement.builder()
                .id(ID)
                .from(DeliveryStatus.UNACKED)
                .dispatchId(DISPATCH_ID)
                .payloadId(NEXT_PAYLOAD_ID)
                .nextDispatchId(NEXT_DISPATCH_ID)
                .dueAt(now)
                .offlineBehavior(DeliveryOfflineBehavior.SKIP)
                .reconnectWindowSeconds(WINDOW_SECONDS)
                .build();

        // execution
        repository.replacePayload(replacement);

        // verifications
        assertThat(updateCaptor.getValue().getUpdateObject().toString())
                .contains("offlineBehavior=SKIP")
                .contains("reconnectWindowSeconds=" + WINDOW_SECONDS);
    }

    private void stubConverterAndTenant() {
        when(mongoTemplate.getConverter()).thenReturn(converter);
        when(mongoTemplate.tenantId()).thenReturn(TENANT_ID);
    }

    private Document unsetFieldsOfTheUpsert() {
        verify(mongoTemplate).upsert(any(Query.class), updateCaptor.capture(), eq(MachineDelivery.class));
        return updateCaptor.getValue().getUpdateObject().get("$unset", Document.class);
    }
}
