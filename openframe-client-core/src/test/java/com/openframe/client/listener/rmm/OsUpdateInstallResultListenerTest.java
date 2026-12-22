package com.openframe.client.listener.rmm;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.service.NatsTopicMachineIdExtractor;
import com.openframe.client.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.data.nats.rmm.model.OsUpdateInstallResultMessage;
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
class OsUpdateInstallResultListenerTest {

    private static final String SUBJECT = "machine.m-42.os-update.install-result";
    private static final String SUBJECT_WITHOUT_A_MACHINE_ID = "machine..os-update.install-result";
    private static final String MACHINE_ID = "m-42";
    private static final String REQUEST_ID = "request-1";
    private static final String IDENTIFIER = "kb-1";
    private static final String ERROR_CODE = "0x80070002";
    private static final Instant STORED_BY_NATS = Instant.parse("2026-11-20T08:20:05.120Z");
    private static final String FAILED_RESULT = "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\","
            + "\"outcome\":\"FAILED\",\"errorCode\":\"0x80070002\"}";
    private static final String RESULT_WITH_A_FIELD_THE_BACKEND_DOES_NOT_KNOW = "{\"requestId\":\"request-1\","
            + "\"identifier\":\"kb-1\",\"outcome\":\"INSTALLED\",\"at\":\"yesterday\"}";
    private static final String INSTALLED_RESULT =
            "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\",\"outcome\":\"INSTALLED\"}";

    @Mock private Connection natsConnection;
    @Mock private OsUpdateOnDeviceService osUpdateOnDeviceService;
    @Mock private Message message;
    @Mock private NatsJetStreamMetaData metaData;
    @Captor private ArgumentCaptor<OsUpdateInstallResultMessage> osUpdateInstallResultMessageCaptor;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final OsUpdateInstallMetrics osUpdateInstallMetrics = new OsUpdateInstallMetrics(meterRegistry);
    private OsUpdateInstallResultListener listener;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new JsonMapper();
        NatsTopicMachineIdExtractor natsTopicMachineIdExtractor = new NatsTopicMachineIdExtractor();
        listener = new OsUpdateInstallResultListener(
                natsConnection, objectMapper, natsTopicMachineIdExtractor, osUpdateOnDeviceService,
                osUpdateInstallMetrics);
    }

    @Test
    void streamAndSubject_areTheOnesTheAgentPublishesOn() {
        // setup

        // execution
        List<String> wireNames = List.of(listener.getStreamName(), listener.getSubject());

        // verifications
        assertThat(wireNames).containsExactly("OS_UPDATE_INSTALL_RESULT", "machine.*.os-update.install-result");
    }

    @Test
    void consumer_oneDurableSharedByEveryPod() {
        // setup

        // execution
        List<String> consumerNames =
                List.of(listener.getConsumerName(), listener.getDeliveryGroup(), listener.getDeliverySubject());

        // verifications
        assertThat(consumerNames).containsExactly("os-update-install-result-processor-v1",
                "os-update-install-result", "machine.os-update.install-result.delivery");
    }

    @Test
    void handleMessage_result_appliedWithTheMachineOfTheSubjectAndTheTimeNatsStoredIt_thenAcked() {
        // setup
        stubMessage(SUBJECT, FAILED_RESULT);
        stubStoredByNats();

        // execution
        listener.handleMessage(message);

        // verifications
        verify(osUpdateOnDeviceService).applyInstallResult(
                eq(MACHINE_ID), osUpdateInstallResultMessageCaptor.capture(), eq(STORED_BY_NATS));
        assertThat(osUpdateInstallResultMessageCaptor.getValue())
                .extracting(OsUpdateInstallResultMessage::getRequestId, OsUpdateInstallResultMessage::getIdentifier,
                        OsUpdateInstallResultMessage::getOutcome, OsUpdateInstallResultMessage::getErrorCode)
                .containsExactly(REQUEST_ID, IDENTIFIER, OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);
        verify(message).ack();
    }

    @Test
    void handleMessage_resultWithAFieldTheBackendDoesNotKnow_appliedWithoutIt_thenAcked() {
        // setup
        stubMessage(SUBJECT, RESULT_WITH_A_FIELD_THE_BACKEND_DOES_NOT_KNOW);
        stubStoredByNats();

        // execution
        listener.handleMessage(message);

        // verifications
        verify(osUpdateOnDeviceService).applyInstallResult(
                eq(MACHINE_ID), osUpdateInstallResultMessageCaptor.capture(), eq(STORED_BY_NATS));
        assertThat(osUpdateInstallResultMessageCaptor.getValue().getOutcome())
                .isEqualTo(OsUpdateInstallResultMessage.Outcome.INSTALLED);
        verify(message).ack();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not json",
            "",
            "[]",
            "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\",\"outcome\":"})
    void handleMessage_payloadThatIsNotAReadableResult_droppedAckedWithoutApplying(String payload) {
        // setup
        stubMessage(SUBJECT, payload);

        // execution
        listener.handleMessage(message);

        // verifications
        verifyNoInteractions(osUpdateOnDeviceService);
        verify(message).ack();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "null",
            "{}",
            "{\"identifier\":\"kb-1\",\"outcome\":\"INSTALLED\"}",
            "{\"requestId\":\" \",\"identifier\":\"kb-1\",\"outcome\":\"INSTALLED\"}",
            "{\"requestId\":\"request-1\",\"outcome\":\"INSTALLED\"}",
            "{\"requestId\":\"request-1\",\"identifier\":\"\",\"outcome\":\"INSTALLED\"}",
            "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\"}"})
    void handleMessage_resultWithoutItsRequestItsUpdateOrItsOutcome_droppedAckedWithoutApplying(String payload) {
        // setup
        stubMessage(SUBJECT, payload);

        // execution
        listener.handleMessage(message);

        // verifications
        verifyNoInteractions(osUpdateOnDeviceService);
        verify(message).ack();
    }

    @Test
    void handleMessage_outcomeTheBackendDoesNotKnow_droppedAckedWithoutApplying() {
        // setup
        stubMessage(SUBJECT, "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\",\"outcome\":\"SUPERSEDED\"}");

        // execution
        listener.handleMessage(message);

        // verifications
        verifyNoInteractions(osUpdateOnDeviceService);
        verify(message).ack();
    }

    @Test
    void handleMessage_subjectWithoutAMachineId_droppedAckedWithoutApplying() {
        // setup
        stubMessage(SUBJECT_WITHOUT_A_MACHINE_ID, INSTALLED_RESULT);

        // execution
        listener.handleMessage(message);

        // verifications
        verifyNoInteractions(osUpdateOnDeviceService);
        verify(message).ack();
        assertThat(failedMessages("MalformedOsUpdateInstallResultException")).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("failuresThatMayPass")
    void handleMessage_resultFailsForAnyOtherReason_notAckedSoNatsDeliversItAgain(RuntimeException failure) {
        // setup
        stubMessage(SUBJECT, INSTALLED_RESULT);
        stubStoredByNats();
        doThrow(failure).when(osUpdateOnDeviceService).applyInstallResult(
                eq(MACHINE_ID), any(OsUpdateInstallResultMessage.class), eq(STORED_BY_NATS));

        // execution
        listener.handleMessage(message);

        // verifications
        verify(osUpdateOnDeviceService).applyInstallResult(
                eq(MACHINE_ID), any(OsUpdateInstallResultMessage.class), eq(STORED_BY_NATS));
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
                new OptimisticLockingFailureException("row changed by a report of the device"),
                new DataAccessResourceFailureException("mongo is down"),
                new IllegalArgumentException("refused while saving, the result itself is readable"),
                new IllegalStateException("row not saved"),
                new NullPointerException("unexpected null"));
    }

    private double failedMessages(String exception) {
        return meterRegistry.get("openframe.rmm.os_update.message.failed")
                .tags("message", "install_result", "exception", exception)
                .counter()
                .count();
    }
}
