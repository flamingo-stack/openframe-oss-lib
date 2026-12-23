package com.openframe.client.listener.rmm;

import com.openframe.client.exception.MalformedOsUpdateInstallResultException;
import com.openframe.client.metrics.OsUpdateDeviceMessage;
import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.service.NatsTopicMachineIdExtractor;
import com.openframe.client.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.data.nats.listener.AbstractJetStreamPushListener;
import com.openframe.data.nats.rmm.model.OsUpdateInstallResultMessage;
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
public class OsUpdateInstallResultListener extends AbstractJetStreamPushListener {

    private final ObjectMapper objectMapper;
    private final NatsTopicMachineIdExtractor natsTopicMachineIdExtractor;
    private final OsUpdateOnDeviceService osUpdateOnDeviceService;
    private final OsUpdateInstallMetrics osUpdateInstallMetrics;

    public OsUpdateInstallResultListener(
            Connection natsConnection,
            ObjectMapper objectMapper,
            NatsTopicMachineIdExtractor natsTopicMachineIdExtractor,
            OsUpdateOnDeviceService osUpdateOnDeviceService,
            OsUpdateInstallMetrics osUpdateInstallMetrics
    ) {
        super(natsConnection);
        this.objectMapper = objectMapper;
        this.natsTopicMachineIdExtractor = natsTopicMachineIdExtractor;
        this.osUpdateOnDeviceService = osUpdateOnDeviceService;
        this.osUpdateInstallMetrics = osUpdateInstallMetrics;
    }

    @Override
    protected String getStreamName() {
        return OsUpdateInstallResultMessage.STREAM;
    }

    @Override
    protected String getSubject() {
        return OsUpdateInstallResultMessage.SUBJECT_FILTER;
    }

    @Override
    protected String getConsumerName() {
        return "os-update-install-result-processor-v1";
    }

    @Override
    protected String getDeliveryGroup() {
        return "os-update-install-result";
    }

    @Override
    protected String getDeliverySubject() {
        return "machine.os-update.install-result.delivery";
    }

    // WARNING: a result that failed for any reason but its own content is not acked: JetStream delivers it again.
    @Override
    protected void handleMessage(Message message) {
        String subject = message.getSubject();
        try {
            applyResult(message);
            message.ack();
        } catch (MalformedOsUpdateInstallResultException permanentlyBad) {
            osUpdateInstallMetrics.recordMessageFailed(OsUpdateDeviceMessage.INSTALL_RESULT, permanentlyBad);
            dropMalformed(message, permanentlyBad);
        } catch (Exception e) {
            osUpdateInstallMetrics.recordMessageFailed(OsUpdateDeviceMessage.INSTALL_RESULT, e);
            log.error("Unexpected error processing OS update install result subject={}", subject, e);
        }
    }

    private void applyResult(Message message) {
        String machineId = extractMachineId(message);
        OsUpdateInstallResultMessage osUpdateInstallResultMessage = readResult(message);
        Instant receivedAt = message.metaData().timestamp().toInstant();
        log.debug("Processing OS update install result: machineId={} receivedAt={}", machineId, receivedAt);
        osUpdateOnDeviceService.applyInstallResult(machineId, osUpdateInstallResultMessage, receivedAt);
    }

    private String extractMachineId(Message message) {
        String subject = message.getSubject();
        try {
            return natsTopicMachineIdExtractor.extract(subject);
        } catch (IllegalArgumentException invalidSubject) {
            throw new MalformedOsUpdateInstallResultException(
                    "OS update install result on an invalid subject", invalidSubject);
        }
    }

    private OsUpdateInstallResultMessage readResult(Message message) {
        byte[] payload = message.getData();
        OsUpdateInstallResultMessage osUpdateInstallResultMessage = parse(payload);
        boolean complete = isComplete(osUpdateInstallResultMessage);
        if (!complete) {
            throw new MalformedOsUpdateInstallResultException(
                    "OS update install result without a requestId, an identifier or a known outcome");
        }
        return osUpdateInstallResultMessage;
    }

    // Null = the payload is the JSON null.
    private OsUpdateInstallResultMessage parse(byte[] payload) {
        try {
            return objectMapper.readValue(payload, OsUpdateInstallResultMessage.class);
        } catch (JacksonException unreadable) {
            throw new MalformedOsUpdateInstallResultException(
                    "OS update install result is not readable JSON", unreadable);
        }
    }

    // osUpdateInstallResultMessage null = the payload was the JSON null.
    private static boolean isComplete(OsUpdateInstallResultMessage osUpdateInstallResultMessage) {
        if (osUpdateInstallResultMessage == null) {
            return false;
        }
        String requestId = osUpdateInstallResultMessage.getRequestId();
        String identifier = osUpdateInstallResultMessage.getIdentifier();
        OsUpdateInstallResultMessage.Outcome outcome = osUpdateInstallResultMessage.getOutcome();
        boolean requestNamed = hasText(requestId);
        boolean updateNamed = hasText(identifier);
        boolean outcomeKnown = outcome != null;
        return requestNamed && updateNamed && outcomeKnown;
    }

    private static void dropMalformed(Message message, Exception permanentlyBad) {
        String subject = message.getSubject();
        byte[] payload = message.getData();
        log.warn("Dropping malformed OS update install result subject={} payloadBytes={}",
                subject, payload.length, permanentlyBad);
        message.ack();
    }
}
