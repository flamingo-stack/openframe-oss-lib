package com.openframe.audit;

import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.UnsentAuditEvent;
import com.openframe.data.mapper.AuditEventMessageMapper;
import com.openframe.data.repository.audit.UnsentAuditEventRepository;
import com.openframe.data.service.AuditEventProducer;
import com.openframe.kafka.exception.KafkaSendFailure;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class AuditKafkaProducer implements AuditEventProducer, SmartInitializingSingleton {

    private static final JsonMapper JSON = new JsonMapper();

    private final KafkaTemplate<String, String> auditKafkaTemplate;
    private final AuditEventMessageMapper mapper;
    private final UnsentAuditEventRepository unsentRepository;
    @Value("${openframe.audit.kafka.topic}")
    private final String topic;
    @Value("${openframe.audit.enabled}")
    private final boolean enabled;

    @Override
    public void afterSingletonsInstantiated() {
        if (!enabled) {
            return;
        }
        try {
            auditKafkaTemplate.partitionsFor(topic);
        } catch (RuntimeException e) {
            String reason = NestedExceptionUtils.getMostSpecificCause(e).getMessage();
            log.info("Audit producer still connecting to Kafka after start: {}", reason);
        }
    }

    @Override
    public boolean send(AuditEvent event) {
        String id = event.getId();
        String message = JSON.writeValueAsString(mapper.toMessage(event));
        try {
            auditKafkaTemplate.send(topic, id, message).whenComplete((_, failure) -> {
                if (failure != null) {
                    keepForResend(id, message, failure);
                }
            });
            return true;
        } catch (RuntimeException e) {
            return keepForResend(id, message, e);
        }
    }

    private boolean keepForResend(String id, String message, Throwable failure) {
        if (KafkaSendFailure.isPermanent(failure)) {
            log.error("Audit event not stored, Kafka never accepts it: {}", message, failure);
            return false;
        }
        try {
            unsentRepository.save(new UnsentAuditEvent(id, message));
            String reason = NestedExceptionUtils.getMostSpecificCause(failure).getMessage();
            log.warn("Audit event {} kept for resending, Kafka did not take it: {}", id, reason);
            return true;
        } catch (RuntimeException e) {
            log.error("Audit event not stored, neither Kafka nor Mongo took it: {}", message, e);
            return false;
        }
    }
}
