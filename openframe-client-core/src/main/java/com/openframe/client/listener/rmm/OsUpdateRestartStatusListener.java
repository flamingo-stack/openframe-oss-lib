package com.openframe.client.listener.rmm;

import com.openframe.client.exception.MalformedOsUpdateRestartStatusException;
import com.openframe.client.metrics.OsUpdateDeviceMessage;
import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.service.NatsTopicMachineIdExtractor;
import com.openframe.data.nats.listener.AbstractJetStreamPushListener;
import com.openframe.data.nats.osupdate.OsUpdateRestartPromptService;
import com.openframe.data.nats.rmm.model.OsUpdateRestartStatusMessage;
import io.nats.client.Connection;
import io.nats.client.Message;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.springframework.util.StringUtils.hasText;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@Slf4j
public class OsUpdateRestartStatusListener extends AbstractJetStreamPushListener {

    private final ObjectMapper objectMapper;
    private final NatsTopicMachineIdExtractor natsTopicMachineIdExtractor;
    private final OsUpdateRestartPromptService osUpdateRestartPromptService;
    private final OsUpdateInstallMetrics osUpdateInstallMetrics;

    public OsUpdateRestartStatusListener(
            Connection natsConnection,
            ObjectMapper objectMapper,
            NatsTopicMachineIdExtractor natsTopicMachineIdExtractor,
            OsUpdateRestartPromptService osUpdateRestartPromptService,
            OsUpdateInstallMetrics osUpdateInstallMetrics
    ) {
        super(natsConnection);
        this.objectMapper = objectMapper;
        this.natsTopicMachineIdExtractor = natsTopicMachineIdExtractor;
        this.osUpdateRestartPromptService = osUpdateRestartPromptService;
        this.osUpdateInstallMetrics = osUpdateInstallMetrics;
    }

    @Override
    protected String getStreamName() {
        return OsUpdateRestartStatusMessage.STREAM;
    }

    @Override
    protected String getSubject() {
        return OsUpdateRestartStatusMessage.SUBJECT_FILTER;
    }

    @Override
    protected String getConsumerName() {
        return "os-update-restart-status-processor-v1";
    }

    @Override
    protected String getDeliveryGroup() {
        return "os-update-restart-status";
    }

    @Override
    protected String getDeliverySubject() {
        return "machine.os-update.restart-status.delivery";
    }

    // WARNING: a status that failed for any reason but its own content is not acked: JetStream delivers it again.
    @Override
    protected void handleMessage(Message message) {
        String subject = message.getSubject();
        try {
            applyStatus(message);
            message.ack();
        } catch (MalformedOsUpdateRestartStatusException permanentlyBad) {
            osUpdateInstallMetrics.recordMessageFailed(OsUpdateDeviceMessage.RESTART_STATUS, permanentlyBad);
            dropMalformed(message, permanentlyBad);
        } catch (Exception e) {
            osUpdateInstallMetrics.recordMessageFailed(OsUpdateDeviceMessage.RESTART_STATUS, e);
            log.error("Unexpected error processing OS update restart status subject={}", subject, e);
        }
    }

    private void applyStatus(Message message) {
        String machineId = extractMachineId(message);
        OsUpdateRestartStatusMessage osUpdateRestartStatusMessage = readStatus(message);
        Instant receivedAt = message.metaData().timestamp().toInstant();
        log.debug("Processing OS update restart status: machineId={} receivedAt={}", machineId, receivedAt);
        osUpdateRestartPromptService.applyRestartStatus(machineId, osUpdateRestartStatusMessage, receivedAt);
        OsUpdateRestartStatusMessage.State state = osUpdateRestartStatusMessage.getState();
        osUpdateInstallMetrics.recordRestartStatus(state);
    }

    private String extractMachineId(Message message) {
        String subject = message.getSubject();
        try {
            return natsTopicMachineIdExtractor.extract(subject);
        } catch (IllegalArgumentException invalidSubject) {
            throw new MalformedOsUpdateRestartStatusException(
                    "OS update restart status on an invalid subject", invalidSubject);
        }
    }

    private OsUpdateRestartStatusMessage readStatus(Message message) {
        byte[] payload = message.getData();
        OsUpdateRestartStatusMessage osUpdateRestartStatusMessage = parse(payload);
        boolean complete = isComplete(osUpdateRestartStatusMessage);
        if (!complete) {
            throw new MalformedOsUpdateRestartStatusException(
                    "OS update restart status without a requestId or a known state");
        }
        return osUpdateRestartStatusMessage;
    }

    // Null = the payload is the JSON null.
    private OsUpdateRestartStatusMessage parse(byte[] payload) {
        try {
            return objectMapper.readValue(payload, OsUpdateRestartStatusMessage.class);
        } catch (JacksonException unreadable) {
            throw new MalformedOsUpdateRestartStatusException(
                    "OS update restart status is not readable JSON", unreadable);
        }
    }

    // osUpdateRestartStatusMessage null = the payload was the JSON null.
    private static boolean isComplete(OsUpdateRestartStatusMessage osUpdateRestartStatusMessage) {
        if (osUpdateRestartStatusMessage == null) {
            return false;
        }
        String requestId = osUpdateRestartStatusMessage.getRequestId();
        OsUpdateRestartStatusMessage.State state = osUpdateRestartStatusMessage.getState();
        boolean requestNamed = hasText(requestId);
        boolean stateKnown = state != null;
        return requestNamed && stateKnown;
    }

    private static void dropMalformed(Message message, Exception permanentlyBad) {
        String subject = message.getSubject();
        byte[] payload = message.getData();
        log.warn("Dropping malformed OS update restart status subject={} payloadBytes={}",
                subject, payload.length, permanentlyBad);
        message.ack();
    }
}
