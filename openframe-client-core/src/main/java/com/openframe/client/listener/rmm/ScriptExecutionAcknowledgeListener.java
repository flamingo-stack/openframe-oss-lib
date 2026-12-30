package com.openframe.client.listener.rmm;

import tools.jackson.databind.ObjectMapper;
import com.openframe.client.service.rmm.ScriptExecutionAcknowledgeService;
import com.openframe.data.nats.listener.AbstractJetStreamPushListener;
import com.openframe.data.nats.rmm.model.ScriptExecutionAcknowledgeMessage;
import io.nats.client.Connection;
import io.nats.client.Message;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Receives device acknowledgments so saved scripts and ad-hoc commands can be
 * marked as running once the agent has registered them.
 */
@Component
@Slf4j
public class ScriptExecutionAcknowledgeListener extends AbstractJetStreamPushListener {

    private static final String ACK_SUBJECT = "machine.%s.execution.acknowledge";

    private final ObjectMapper objectMapper;
    private final ScriptExecutionAcknowledgeService acknowledgeService;

    public ScriptExecutionAcknowledgeListener(
            Connection natsConnection,
            ObjectMapper objectMapper,
            ScriptExecutionAcknowledgeService acknowledgeService
    ) {
        super(natsConnection);
        this.objectMapper = objectMapper;
        this.acknowledgeService = acknowledgeService;
    }

    @Override
    protected String getStreamName() {
        return "EXECUTION_ACKNOWLEDGE";
    }

    @Override
    protected String getSubject() {
        return ACK_SUBJECT.formatted("*");
    }

    @Override
    protected String getConsumerName() {
        return "execution-acknowledge-processor-v1";
    }

    @Override
    protected String getDeliveryGroup() {
        return "execution-acknowledge";
    }

    @Override
    protected String getDeliverySubject() {
        return "machine.execution.acknowledge.delivery";
    }

    @Override
    protected void handleMessage(Message message) {
        String payload = new String(message.getData(), StandardCharsets.UTF_8);
        try {
            ScriptExecutionAcknowledgeMessage ack = objectMapper.readValue(payload, ScriptExecutionAcknowledgeMessage.class);
            processAcknowledgment(message, ack);
        } catch (Exception e) {
            log.error("Unexpected error processing execution ack: {}", payload, e);
        }
    }

    private void processAcknowledgment(Message message, ScriptExecutionAcknowledgeMessage ack) {
        if (ACK_SUBJECT.formatted(ack.getMachineId()).equals(message.getSubject())) {
            acknowledgeService.acknowledge(ack);
        } else {
            log.warn("Execution acknowledgment device does not match the subject: subject={} executionId={}",
                    message.getSubject(), ack.getExecutionId());
        }
        message.ack();
    }
}
