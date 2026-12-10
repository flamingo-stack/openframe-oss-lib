package com.openframe.audit;

import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.UnsentAuditEvent;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.repository.audit.UnsentAuditEventRepository;
import com.openframe.kafka.config.AuditKafkaAutoConfiguration;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// A real broker and the audit's own producer settings: what lands on the topic, and where an event goes when Kafka does not take it.
@Testcontainers
@ExtendWith(MockitoExtension.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class AuditKafkaProducerIT {

    private static final String EVENT_ID = "01JCB5Y0000000000000000001";
    private static final String NOTHING_LISTENS_HERE = "localhost:1";
    private static final short ONE_REPLICA = 1;

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:4.0.0"));

    @Mock private UnsentAuditEventRepository unsentRepository;

    @Test
    @Timeout(60)
    void send_brokerUp_putsTheEventOnTheTopicInTheShapePinotReads() throws Exception {
        // setup
        String topic = newTopic();
        Date dueAt = Date.from(Instant.parse("2026-02-03T04:05:06Z"));
        AuditEvent event = AuditEvent.builder()
                .id(EVENT_ID)
                .schemaVersion(AuditEvent.SCHEMA_VERSION)
                .occurredAt(Instant.parse("2026-11-12T10:00:00.123Z"))
                .action("ticket.update")
                .outcome(AuditOutcome.SUCCESS)
                .actorRoles(List.of("ADMIN", "OWNER"))
                .details(Map.of("phase", "requested"))
                .changes(Map.of("dueAt", new AuditChange(null, dueAt)))
                .build();

        // execution
        boolean stored = producerTo(KAFKA.getBootstrapServers(), topic).send(event);

        // verifications
        assertThat(stored).isTrue();
        ConsumerRecord<String, String> sent = firstRecordOf(topic);
        assertThat(sent.key()).isEqualTo(EVENT_ID);
        assertThat(sent.value()).isEqualTo("{\"action\":\"ticket.update\",\"actorRoles\":[\"ADMIN\",\"OWNER\"],"
                + "\"changes\":\"{\\\"dueAt\\\": {\\\"after\\\": \\\"2026-02-03T04:05:06Z\\\"}}\","
                + "\"details\":\"{\\\"phase\\\": \\\"requested\\\"}\",\"id\":\"01JCB5Y0000000000000000001\","
                + "\"occurredAt\":1794477600123,\"outcome\":\"SUCCESS\",\"schemaVersion\":1}");
        verifyNoInteractions(unsentRepository);
    }

    @Test
    @Timeout(30)
    void send_brokerUnreachable_keepsTheEventForResending() {
        // setup
        AuditEvent event = AuditEvent.builder().id(EVENT_ID).occurredAt(Instant.EPOCH).build();

        // execution
        boolean stored = producerTo(NOTHING_LISTENS_HERE, "shared.audit.events").send(event);

        // verifications
        assertThat(stored).isTrue();
        verify(unsentRepository).save(new UnsentAuditEvent(EVENT_ID,
                "{\"id\":\"01JCB5Y0000000000000000001\",\"occurredAt\":0,\"schemaVersion\":0}"));
    }

    @Test
    @Timeout(60)
    void send_eventOverKafkasSizeLimit_isRefusedAndKeptNowhere() throws Exception {
        // setup
        String topic = newTopic();
        Map<String, Object> twoMegabytes = Map.of("output", "x".repeat(2_000_000));
        AuditEvent event = AuditEvent.builder().id(EVENT_ID).occurredAt(Instant.EPOCH).details(twoMegabytes).build();

        // execution
        boolean stored = producerTo(KAFKA.getBootstrapServers(), topic).send(event);

        // verifications
        assertThat(stored).isFalse();
        verifyNoInteractions(unsentRepository);
    }

    private AuditKafkaProducer producerTo(String bootstrapServers, String topic) {
        AuditKafkaAutoConfiguration kafka = new AuditKafkaAutoConfiguration();
        var template = kafka.auditKafkaTemplate(kafka.auditKafkaProducerFactory(bootstrapServers));
        AuditEventMessageMapperImpl messageMapper = new AuditEventMessageMapperImpl();
        messageMapper.documentConverter = new AuditDocumentConverter(mongoConverter());
        return new AuditKafkaProducer(template, messageMapper, unsentRepository, topic, true);
    }

    private static String newTopic() throws Exception {
        String topic = "audit-it-" + UUID.randomUUID();
        Map<String, Object> adminProperties = Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        try (AdminClient admin = AdminClient.create(adminProperties)) {
            admin.createTopics(List.of(new NewTopic(topic, 1, ONE_REPLICA))).all().get(30, TimeUnit.SECONDS);
        }
        return topic;
    }

    private static ConsumerRecord<String, String> firstRecordOf(String topic) {
        Map<String, Object> consumerProperties = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<TopicPartition> onlyPartition = List.of(new TopicPartition(topic, 0));
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProperties)) {
            consumer.assign(onlyPartition);
            consumer.seekToBeginning(onlyPartition);
            return consumer.poll(Duration.ofSeconds(30)).iterator().next();
        }
    }

    private static MongoConverter mongoConverter() {
        MongoCustomConversions conversions = new MongoCustomConversions(List.of());
        MongoMappingContext mappingContext = new MongoMappingContext();
        mappingContext.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        MappingMongoConverter converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, mappingContext);
        converter.setCustomConversions(conversions);
        converter.afterPropertiesSet();
        return converter;
    }
}
