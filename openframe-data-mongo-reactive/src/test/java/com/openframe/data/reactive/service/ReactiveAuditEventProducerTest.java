package com.openframe.data.reactive.service;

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
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.timeout;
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
    private static final TimeoutException KAFKA_UNREACHABLE = new TimeoutException("Topic not present in metadata");

    @Mock private KafkaTemplate<String, String> auditKafkaTemplate;
    @Mock private AuditEventMessageMapper mapper;
    @Mock private ReactiveUnsentAuditEventRepository unsentRepository;
    @Mock private AuditTopicResolver topicResolver;

    @InjectMocks private ReactiveAuditEventProducer producer;

    @Test
    void send_kafkaTakesTheEvent_keepsNothingForResending() {
        // setup
        AuditEvent event = mappedEvent();
        CompletableFuture<SendResult<String, String>> taken = new CompletableFuture<>();
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenReturn(taken);

        // execution
        producer.send(event, REQUEST_CONTEXT);
        await().until(() -> taken.getNumberOfDependents() > 0);
        taken.complete(null);

        // verifications
        verifyNoInteractions(unsentRepository);
    }

    @Test
    void send_kafkaUnreachable_keepsTheEventForResending() {
        // setup
        AuditEvent event = mappedEvent();
        kafkaThrows(KAFKA_UNREACHABLE);
        when(unsentRepository.save(UNSENT)).thenReturn(Mono.just(UNSENT));

        // execution
        producer.send(event, REQUEST_CONTEXT);

        // verifications
        verify(unsentRepository, timeout(5000)).save(UNSENT);
    }

    @Test
    void send_kafkaFailsAfterTakingTheEvent_keepsItInTheDatabaseOfTheRequest() throws InterruptedException {
        // setup
        AuditEvent event = mappedEvent();
        CompletableFuture<SendResult<String, String>> failed =
                CompletableFuture.failedFuture(new TimeoutException("Expiring 1 record(s)"));
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenReturn(failed);
        BlockingQueue<String> domainsOfTheSave = new LinkedBlockingQueue<>();
        when(unsentRepository.save(UNSENT)).thenReturn(savedInContext(domainsOfTheSave));

        // execution
        producer.send(event, REQUEST_CONTEXT);

        // verifications
        assertThat(domainsOfTheSave.poll(5, TimeUnit.SECONDS)).isEqualTo("qa");
    }

    @Test
    void send_kafkaNeverAcceptsTheEvent_logsItAndKeepsNothing(CapturedOutput output) {
        // setup
        AuditEvent event = mappedEvent();
        kafkaThrows(new RecordTooLargeException("over the size limit"));

        // execution
        producer.send(event, REQUEST_CONTEXT);

        // verifications
        awaitLine(output, "Audit event not stored, Kafka never accepts it: " + MESSAGE);
        verifyNoInteractions(unsentRepository);
    }

    private AuditEvent mappedEvent() {
        AuditEvent event = AuditEvent.builder().id(EVENT_ID).build();
        when(topicResolver.topicOf(REQUEST_CONTEXT)).thenReturn(TOPIC);
        when(mapper.toMessage(event)).thenReturn(AuditEventMessage.builder().id(EVENT_ID).build());
        return event;
    }

    private void kafkaThrows(Exception cause) {
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenThrow(new KafkaException("Send failed", cause));
    }

    private static Mono<UnsentAuditEvent> savedInContext(BlockingQueue<String> domains) {
        return Mono.deferContextual(context -> {
            domains.add(context.get("sharedDomain"));
            return Mono.just(UNSENT);
        });
    }

    private static void awaitLine(CapturedOutput output, String line) {
        await().untilAsserted(() -> assertThat(output).contains(line));
    }
}
