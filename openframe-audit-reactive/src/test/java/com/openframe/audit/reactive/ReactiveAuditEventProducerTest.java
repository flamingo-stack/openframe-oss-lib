package com.openframe.audit.reactive;

import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.UnsentAuditEvent;
import com.openframe.data.mapper.AuditEventMessageMapper;
import com.openframe.data.model.audit.AuditEventMessage;
import com.openframe.data.reactive.repository.audit.ReactiveUnsentAuditEventRepository;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class ReactiveAuditEventProducerTest {

    private static final String TOPIC = "shared.audit.events";
    private static final String EVENT_ID = "event-1";
    private static final String MESSAGE = "{\"id\":\"event-1\",\"occurredAt\":0,\"schemaVersion\":0}";
    private static final UnsentAuditEvent UNSENT = new UnsentAuditEvent(EVENT_ID, MESSAGE);
    private static final ContextView REQUEST_CONTEXT = Context.of("sharedDomain", "qa");

    @Mock private KafkaTemplate<String, String> auditKafkaTemplate;
    @Mock private AuditEventMessageMapper mapper;
    @Mock private ReactiveUnsentAuditEventRepository unsentRepository;
    @Mock private AuditTopicResolver topicResolver;

    @InjectMocks private ReactiveAuditEventProducer producer;

    private final AtomicReference<String> threadOfTheSend = new AtomicReference<>();
    private final AtomicReference<String> domainOfTheSave = new AtomicReference<>();

    @Test
    void send_kafkaTakesTheEvent_keepsNothingForResending() {
        // setup
        AuditEvent event = mappedEvent();
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenReturn(CompletableFuture.completedFuture(null));

        // execution
        send(event);

        // verifications
        verifyNoInteractions(unsentRepository);
    }

    @Test
    void send_anyEvent_callsKafkaOutsideTheThreadOfTheCaller() {
        // setup
        AuditEvent event = mappedEvent();
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenAnswer(this::keepThreadName);

        // execution
        send(event);

        // verifications
        assertThat(threadOfTheSend.get()).startsWith("boundedElastic");
    }

    @Test
    void send_kafkaUnreachable_keepsTheEventForResending() {
        // setup
        AuditEvent event = mappedEvent();
        kafkaThrows(new TimeoutException("Topic not present in metadata"));
        when(unsentRepository.save(UNSENT)).thenReturn(Mono.just(UNSENT));

        // execution
        send(event);

        // verifications
        verify(unsentRepository).save(UNSENT);
    }

    @Test
    void send_kafkaFailsAfterTakingTheEvent_keepsItInTheDatabaseOfTheRequest() {
        // setup
        AuditEvent event = mappedEvent();
        CompletableFuture<SendResult<String, String>> failed =
                CompletableFuture.failedFuture(new TimeoutException("Expiring 1 record(s)"));
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenReturn(failed);
        when(unsentRepository.save(UNSENT)).thenReturn(Mono.deferContextual(this::saveInContext));

        // execution
        send(event);

        // verifications
        assertThat(domainOfTheSave).hasValue("qa");
    }

    @Test
    void send_kafkaNeverAcceptsTheEvent_logsItAndKeepsNothing(CapturedOutput output) {
        // setup
        AuditEvent event = mappedEvent();
        kafkaThrows(new RecordTooLargeException("over the size limit"));

        // execution
        send(event);

        // verifications
        assertThat(output).contains("Audit event not stored, Kafka never accepts it: " + MESSAGE);
        verifyNoInteractions(unsentRepository);
    }

    @Test
    void send_kafkaUnreachableAndTheSaveFails_logsTheEvent(CapturedOutput output) {
        // setup
        AuditEvent event = mappedEvent();
        kafkaThrows(new TimeoutException("Topic not present in metadata"));
        when(unsentRepository.save(UNSENT))
                .thenReturn(Mono.error(new DataAccessResourceFailureException("Mongo unreachable")));

        // execution
        send(event);

        // verifications
        assertThat(output).contains("Audit event not stored, neither Kafka nor Mongo took it: " + MESSAGE);
    }

    private void send(AuditEvent event) {
        producer.send(event).contextWrite(REQUEST_CONTEXT).block(Duration.ofSeconds(5));
    }

    private AuditEvent mappedEvent() {
        AuditEvent event = AuditEvent.builder().id(EVENT_ID).build();
        when(topicResolver.topicOf(argThat(context -> "qa".equals(context.get("sharedDomain"))))).thenReturn(TOPIC);
        when(mapper.toMessage(event)).thenReturn(AuditEventMessage.builder().id(EVENT_ID).build());
        return event;
    }

    private void kafkaThrows(Exception cause) {
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenThrow(new KafkaException("Send failed", cause));
    }

    private CompletableFuture<SendResult<String, String>> keepThreadName(InvocationOnMock call) {
        threadOfTheSend.set(Thread.currentThread().getName());
        return CompletableFuture.completedFuture(null);
    }

    private Mono<UnsentAuditEvent> saveInContext(ContextView context) {
        domainOfTheSave.set(context.get("sharedDomain"));
        return Mono.just(UNSENT);
    }
}
