package com.openframe.audit.reactive;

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

    public Mono<Void> send(AuditEvent event) {
        String id = event.getId();
        String message = JSON.writeValueAsString(mapper.toMessage(event));
        return Mono.deferContextual(requestContext -> sendToKafka(topicResolver.topicOf(requestContext), id, message))
                .onErrorResume(failure -> keepForResend(id, message, failure))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Void> sendToKafka(String topic, String id, String message) {
        return Mono.fromFuture(auditKafkaTemplate.send(topic, id, message)).then();
    }

    private Mono<Void> keepForResend(String id, String message, Throwable failure) {
        if (KafkaSendFailure.isPermanent(failure)) {
            log.error("Audit event not stored, Kafka never accepts it: {}", message, failure);
            return Mono.empty();
        }
        return unsentRepository.save(new UnsentAuditEvent(id, message))
                .doOnSuccess(_ -> logKeptForResend(id, failure))
                .doOnError(e -> log.error("Audit event not stored, neither Kafka nor Mongo took it: {}", message, e))
                .onErrorComplete()
                .then();
    }

    private static void logKeptForResend(String id, Throwable failure) {
        String reason = NestedExceptionUtils.getMostSpecificCause(failure).getMessage();
        log.warn("Audit event {} kept for resending, Kafka did not take it: {}", id, reason);
    }
}
