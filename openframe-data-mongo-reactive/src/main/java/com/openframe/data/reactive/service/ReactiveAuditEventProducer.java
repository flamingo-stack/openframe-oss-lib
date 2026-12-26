package com.openframe.data.reactive.service;

import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.UnsentAuditEvent;
import com.openframe.data.mapper.AuditEventMessageMapper;
import com.openframe.data.reactive.repository.audit.ReactiveUnsentAuditEventRepository;
import com.openframe.kafka.exception.KafkaSendFailure;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.util.context.ContextView;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReactiveAuditEventProducer {

    private static final JsonMapper JSON = new JsonMapper();

    private final KafkaTemplate<String, String> auditKafkaTemplate;
    private final AuditEventMessageMapper mapper;
    private final ReactiveUnsentAuditEventRepository unsentRepository;
    private final AuditTopicResolver topicResolver;

    public void send(AuditEvent event, ContextView requestContext) {
        String id = event.getId();
        String topic = topicResolver.topicOf(requestContext);
        String message = JSON.writeValueAsString(mapper.toMessage(event));
        Mono.fromFuture(() -> auditKafkaTemplate.send(topic, id, message))
                .then()
                .onErrorResume(failure -> keepForResend(id, message, failure))
                .contextWrite(requestContext)
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe();
    }

    private Mono<Void> keepForResend(String id, String message, Throwable failure) {
        if (KafkaSendFailure.isPermanent(failure)) {
            log.error("Audit event not stored, Kafka never accepts it: {}", message, failure);
            return Mono.empty();
        }
        return Mono.defer(() -> unsentRepository.save(new UnsentAuditEvent(id, message)))
                .doOnSuccess(_ -> logKeptForResend(id, failure))
                .then()
                .onErrorResume(e -> lost(message, e));
    }

    private static Mono<Void> lost(String message, Throwable failure) {
        log.error("Audit event not stored, neither Kafka nor Mongo took it: {}", message, failure);
        return Mono.empty();
    }

    private static void logKeptForResend(String id, Throwable failure) {
        String reason = NestedExceptionUtils.getMostSpecificCause(failure).getMessage();
        log.warn("Audit event {} kept for resending, Kafka did not take it: {}", id, reason);
    }
}
