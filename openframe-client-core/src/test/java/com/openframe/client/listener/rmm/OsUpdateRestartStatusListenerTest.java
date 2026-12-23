package com.openframe.client.listener.rmm;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.service.NatsTopicMachineIdExtractor;
import com.openframe.data.nats.osupdate.OsUpdateRestartPromptService;
import com.openframe.data.nats.rmm.model.OsUpdateRestartStatusMessage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.nats.client.Connection;
import io.nats.client.Message;
import io.nats.client.impl.NatsJetStreamMetaData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateRestartStatusListenerTest {

    private static final String SUBJECT = "machine.m-42.os-update.restart-status";
    private static final String SUBJECT_WITHOUT_A_MACHINE_ID = "machine..os-update.restart-status";
    private static final String MACHINE_ID = "m-42";
    private static final String REQUEST_ID = "request-1";
    private static final Instant STORED_BY_NATS = Instant.parse("2026-12-10T08:20:05.120Z");
    private static final String POSTPONED_STATUS = "{\"requestId\":\"request-1\",\"state\":\"POSTPONED\"}";
    // As the chat sends it.
    private static final String RESTART_NOW_STATUS = "{\"eventId\":\"event-1\",\"requestId\":\"request-1\","
            + "\"machineId\":\"machine-1\",\"at\":\"2026-12-14T10:00:00.000Z\",\"state\":\"RESTART_NOW\"}";
    private static final String STATUS_WITH_A_FIELD_THE_BACKEND_DOES_NOT_KNOW =
            "{\"requestId\":\"request-1\",\"state\":\"ASKED\",\"at\":\"yesterday\"}";

    @Mock private Connection natsConnection;
    @Mock private OsUpdateRestartPromptService osUpdateRestartPromptService;
    @Mock private Message message;
    @Mock private NatsJetStreamMetaData metaData;
    @Captor private ArgumentCaptor<OsUpdateRestartStatusMessage> osUpdateRestartStatusMessageCaptor;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final OsUpdateInstallMetrics osUpdateInstallMetrics = new OsUpdateInstallMetrics(meterRegistry);
    private OsUpdateRestartStatusListener listener;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new JsonMapper();
        NatsTopicMachineIdExtractor natsTopicMachineIdExtractor = new NatsTopicMachineIdExtractor();
        listener = new OsUpdateRestartStatusListener(
                natsConnection, objectMapper, natsTopicMachineIdExtractor, osUpdateRestartPromptService,
                osUpdateInstallMetrics);
    }

    @Test
    void streamAndSubject_areTheOnesTheAgentPublishesOn() {
        // setup

        // execution
        List<String> wireNames = List.of(listener.getStreamName(), listener.getSubject());

        // verifications
        assertThat(wireNames).containsExactly("OS_UPDATE_RESTART_STATUS", "machine.*.os-update.restart-status");
    }

    @Test
    void consumer_oneDurableSharedByEveryPod() {
        // setup

        // execution
        List<String> consumerNames =
                List.of(listener.getConsumerName(), listener.getDeliveryGroup(), listener.getDeliverySubject());

        // verifications
        assertThat(consumerNames).containsExactly("os-update-restart-status-processor-v1",
                "os-update-restart-status", "machine.os-update.restart-status.delivery");
    }

    @Test
    void handleMessage_status_appliedWithTheMachineOfTheSubjectAndTheTimeNatsStoredIt_thenAcked() {
        // setup
        stubMessage(SUBJECT, POSTPONED_STATUS);
        stubStoredByNats();

        // execution
        listener.handleMessage(message);

        // verifications
        verify(osUpdateRestartPromptService).applyRestartStatus(
                eq(MACHINE_ID), osUpdateRestartStatusMessageCaptor.capture(), eq(STORED_BY_NATS));
        assertThat(osUpdateRestartStatusMessageCaptor.getValue())
                .extracting(OsUpdateRestartStatusMessage::getRequestId, OsUpdateRestartStatusMessage::getState)
                .containsExactly(REQUEST_ID, OsUpdateRestartStatusMessage.State.POSTPONED);
        verify(message).ack();
    }

    @Test
    void handleMessage_statusWithAFieldTheBackendDoesNotKnow_appliedWithoutIt_thenAcked() {
        // setup
        stubMessage(SUBJECT, STATUS_WITH_A_FIELD_THE_BACKEND_DOES_NOT_KNOW);
        stubStoredByNats();

        // execution
        listener.handleMessage(message);

        // verifications
        verify(osUpdateRestartPromptService).applyRestartStatus(
                eq(MACHINE_ID), osUpdateRestartStatusMessageCaptor.capture(), eq(STORED_BY_NATS));
        assertThat(osUpdateRestartStatusMessageCaptor.getValue().getState())
                .isEqualTo(OsUpdateRestartStatusMessage.State.ASKED);
        verify(message).ack();
    }

    @Test
    void handleMessage_restartNowOfTheChat_applied_thenAcked() {
        // setup
        stubMessage(SUBJECT, RESTART_NOW_STATUS);
        stubStoredByNats();

        // execution
        listener.handleMessage(message);

        // verifications
        verify(osUpdateRestartPromptService).applyRestartStatus(
                eq(MACHINE_ID), osUpdateRestartStatusMessageCaptor.capture(), eq(STORED_BY_NATS));
        assertThat(osUpdateRestartStatusMessageCaptor.getValue())
                .extracting(OsUpdateRestartStatusMessage::getRequestId, OsUpdateRestartStatusMessage::getState)
                .containsExactly(REQUEST_ID, OsUpdateRestartStatusMessage.State.RESTART_NOW);
        verify(message).ack();
    }

    @Test
    void handleMessage_restartDroppedByTheAgent_applied_thenAcked() {
        // setup
        stubMessage(SUBJECT, """
                {"eventId":"request-1-dropped","requestId":"request-1","machineId":"machine-1",\
                "at":"2026-12-18T10:00:00Z","state":"DROPPED"}""");
        stubStoredByNats();

        // execution
        listener.handleMessage(message);

        // verifications
        verify(osUpdateRestartPromptService).applyRestartStatus(
                eq(MACHINE_ID), osUpdateRestartStatusMessageCaptor.capture(), eq(STORED_BY_NATS));
        assertThat(osUpdateRestartStatusMessageCaptor.getValue())
                .extracting(OsUpdateRestartStatusMessage::getRequestId, OsUpdateRestartStatusMessage::getState)
                .containsExactly(REQUEST_ID, OsUpdateRestartStatusMessage.State.DROPPED);
        verify(message).ack();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "", "[]", "{\"requestId\":\"request-1\",\"state\":"})
    void handleMessage_payloadThatIsNotAReadableStatus_droppedAckedWithoutApplying(String payload) {
        // setup
        stubMessage(SUBJECT, payload);

        // execution
        listener.handleMessage(message);

        // verifications
        verifyNoInteractions(osUpdateRestartPromptService);
        verify(message).ack();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "null",
            "{}",
            "{\"state\":\"POSTPONED\"}",
            "{\"requestId\":\" \",\"state\":\"POSTPONED\"}",
            "{\"requestId\":\"request-1\"}",
            "{\"requestId\":\"request-1\",\"state\":\"SNOOZED\"}"})
    void handleMessage_statusWithoutItsRequestOrAKnownState_droppedAckedWithoutApplying(String payload) {
        // setup
        stubMessage(SUBJECT, payload);

        // execution
        listener.handleMessage(message);

        // verifications
        verifyNoInteractions(osUpdateRestartPromptService);
        verify(message).ack();
    }

    @Test
    void handleMessage_subjectWithoutAMachineId_droppedAckedWithoutApplying() {
        // setup
        stubMessage(SUBJECT_WITHOUT_A_MACHINE_ID, POSTPONED_STATUS);

        // execution
        listener.handleMessage(message);

        // verifications
        verifyNoInteractions(osUpdateRestartPromptService);
        verify(message).ack();
        assertThat(failedMessages("MalformedOsUpdateRestartStatusException")).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("failuresThatMayPass")
    void handleMessage_statusFailsForAnyOtherReason_notAckedSoNatsDeliversItAgain(RuntimeException failure) {
        // setup
        stubMessage(SUBJECT, POSTPONED_STATUS);
        stubStoredByNats();
        doThrow(failure).when(osUpdateRestartPromptService).applyRestartStatus(
                eq(MACHINE_ID), any(OsUpdateRestartStatusMessage.class), eq(STORED_BY_NATS));

        // execution
        listener.handleMessage(message);

        // verifications
        verify(osUpdateRestartPromptService).applyRestartStatus(
                eq(MACHINE_ID), any(OsUpdateRestartStatusMessage.class), eq(STORED_BY_NATS));
        verify(message, never()).ack();
        String exception = failure.getClass().getSimpleName();
        assertThat(failedMessages(exception)).isEqualTo(1);
    }

    private void stubMessage(String subject, String payload) {
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        when(message.getSubject()).thenReturn(subject);
        when(message.getData()).thenReturn(payloadBytes);
    }

    private void stubStoredByNats() {
        when(message.metaData()).thenReturn(metaData);
        when(metaData.timestamp()).thenReturn(STORED_BY_NATS.atZone(ZoneOffset.UTC));
    }

    private static Stream<RuntimeException> failuresThatMayPass() {
        return Stream.of(
                new OptimisticLockingFailureException("state changed by a report of the device"),
                new DataAccessResourceFailureException("mongo is down"),
                new IllegalStateException("not saved"),
                new NullPointerException("unexpected null"));
    }

    private double failedMessages(String exception) {
        return meterRegistry.get("openframe.rmm.os_update.message.failed")
                .tags("message", "restart_status", "exception", exception)
                .counter()
                .count();
    }
}
