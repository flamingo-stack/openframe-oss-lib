package com.openframe.audit;

import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.UnsentAuditEvent;
import com.openframe.data.mapper.AuditEventMessageMapper;
import com.openframe.data.model.audit.AuditEventMessage;
import com.openframe.data.repository.audit.UnsentAuditEventRepository;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditKafkaProducerTest {

    private static final String TOPIC = "shared.audit.events";
    private static final String EVENT_ID = "event-1";
    private static final String MESSAGE = "{\"id\":\"event-1\",\"occurredAt\":0,\"schemaVersion\":0}";

    @Mock private KafkaTemplate<String, String> auditKafkaTemplate;
    @Mock private AuditEventMessageMapper messageMapper;
    @Mock private UnsentAuditEventRepository unsentRepository;

    private AuditKafkaProducer producer;

    @BeforeEach
    void setUp() {
        producer = new AuditKafkaProducer(auditKafkaTemplate, messageMapper, unsentRepository, TOPIC, true);
    }

    @Test
    void afterSingletonsInstantiated_auditOn_asksKafkaAboutTheTopic() {
        // execution
        producer.afterSingletonsInstantiated();

        // verifications
        verify(auditKafkaTemplate).partitionsFor(TOPIC);
    }

    @Test
    void afterSingletonsInstantiated_kafkaUnreachable_startsAnyway() {
        // setup
        when(auditKafkaTemplate.partitionsFor(TOPIC))
                .thenThrow(new KafkaException("No metadata", new TimeoutException("Topic not present in metadata")));

        // execution and verifications
        assertThatCode(producer::afterSingletonsInstantiated).doesNotThrowAnyException();
    }

    @Test
    void afterSingletonsInstantiated_auditOff_doesNotConnect() {
        // setup
        AuditKafkaProducer switchedOff =
                new AuditKafkaProducer(auditKafkaTemplate, messageMapper, unsentRepository, TOPIC, false);

        // execution
        switchedOff.afterSingletonsInstantiated();

        // verifications
        verifyNoInteractions(auditKafkaTemplate);
    }

    @Test
    void send_kafkaConfirmsTheEvent_keepsNothingForResending() {
        // setup
        AuditEvent event = mappedEvent();
        CompletableFuture<SendResult<String, String>> sending = new CompletableFuture<>();
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenReturn(sending);

        // execution
        producer.send(event);
        sending.complete(null);

        // verifications
        verifyNoInteractions(unsentRepository);
    }

    @Test
    void send_kafkaFailsAfterTakingTheEvent_keepsItForResending() {
        // setup
        AuditEvent event = mappedEvent();
        CompletableFuture<SendResult<String, String>> sending = new CompletableFuture<>();
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenReturn(sending);

        // execution
        boolean stored = producer.send(event);
        sending.completeExceptionally(new TimeoutException("Expiring 1 record(s)"));

        // verifications
        assertThat(stored).isTrue();
        verify(unsentRepository).save(new UnsentAuditEvent(EVENT_ID, MESSAGE));
    }

    @Test
    void send_kafkaUnreachable_keepsTheEventForResendingAndReturnsTrue() {
        // setup
        AuditEvent event = mappedEvent();
        kafkaRefusesWith(new TimeoutException("Topic not present in metadata"));

        // execution
        boolean stored = producer.send(event);

        // verifications
        assertThat(stored).isTrue();
        verify(unsentRepository).save(new UnsentAuditEvent(EVENT_ID, MESSAGE));
    }

    @Test
    void send_kafkaNeverAcceptsTheEvent_returnsFalseAndKeepsNothingForResending() {
        // setup
        AuditEvent event = mappedEvent();
        kafkaRefusesWith(new RecordTooLargeException("over the size limit"));

        // execution
        boolean stored = producer.send(event);

        // verifications
        assertThat(stored).isFalse();
        verifyNoInteractions(unsentRepository);
    }

    @Test
    void send_kafkaUnreachableAndTheSaveFails_returnsFalse() {
        // setup
        AuditEvent event = mappedEvent();
        kafkaRefusesWith(new TimeoutException("Topic not present in metadata"));
        when(unsentRepository.save(new UnsentAuditEvent(EVENT_ID, MESSAGE)))
                .thenThrow(new DataAccessResourceFailureException("mongo down"));

        // execution
        boolean stored = producer.send(event);

        // verifications
        assertThat(stored).isFalse();
    }

    private AuditEvent mappedEvent() {
        AuditEvent event = AuditEvent.builder().id(EVENT_ID).build();
        when(messageMapper.toMessage(event)).thenReturn(AuditEventMessage.builder().id(EVENT_ID).build());
        return event;
    }

    private void kafkaRefusesWith(Exception cause) {
        when(auditKafkaTemplate.send(TOPIC, EVENT_ID, MESSAGE)).thenThrow(new KafkaException("Send failed", cause));
    }
}
