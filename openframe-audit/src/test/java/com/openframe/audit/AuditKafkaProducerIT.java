package com.openframe.audit;

import com.openframe.audit.targets.AuditTargetRegistry;
import com.openframe.audit.targets.AuditTargetRepository;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.UnsentAuditEvent;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.mapper.AuditEventMapperImpl;
import com.openframe.data.mapper.AuditEventMessageMapperImpl;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.audit.UnsentAuditEventRepository;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditDocumentConverter;
import com.openframe.data.service.AuditTenantResolver;
import com.openframe.kafka.config.AuditKafkaAutoConfiguration;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class AuditKafkaProducerIT {

    private static final String EVENT_ID = "01JCB5Y0000000000000000001";
    private static final String NOTHING_LISTENS_HERE = "localhost:1";
    private static final short ONE_REPLICA = 1;
    private static final int PRODUCER_CLOSE_TIMEOUT_SECONDS = 1;
    private static final String TENANT_ID = "tenant-1";
    private static final String USER_ID = "technician-1";
    private static final String INCIDENT_ID = "incident-1";

    private static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:4.0.0");
    private static final KafkaContainer KAFKA = new KafkaContainer(KAFKA_IMAGE);

    @Mock private UnsentAuditEventRepository unsentRepository;
    private ProducerFactory<String, String> producerFactory;

    @BeforeAll
    static void startBroker() {
        KAFKA.start();
    }

    @AfterAll
    static void stopBroker() {
        KAFKA.stop();
    }

    @AfterEach
    void closeProducer() {
        if (producerFactory != null) {
            producerFactory.reset();
        }
    }

    @Test
    @Execution(ExecutionMode.CONCURRENT)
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
    @Execution(ExecutionMode.CONCURRENT)
    @Timeout(30)
    void record_reportDownload_keepsRequestTimeTechnicianAndIncident() throws Exception {
        // setup
        String topic = newTopic();
        AuditRecorder recorder = recorderTo(topic);
        AuditActor actor = AuditActor.fromUser(USER_ID, "technician@example.com", List.of("TECHNICIAN"),
                TENANT_ID, "super-tenant");
        AuditContext context = new AuditContext(actor, new AuditRequestInfo(null, null, "request-1", null), null);
        Instant requestTime = Instant.parse("2026-11-12T10:00:00.123Z");
        AuditEntry entry = AuditEntry.builder().id(EVENT_ID)
                .action(AuditAction.INSIGHT_GROUP_INSURANCE_REPORT_DOWNLOAD)
                .occurredAt(requestTime)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(INCIDENT_ID)
                .build();

        // execution
        boolean stored = recorder.record(entry, context);

        // verifications
        assertThat(stored).isTrue();
        ConsumerRecord<String, String> sent = firstRecordOf(topic);
        assertThat(sent.key()).isEqualTo(EVENT_ID);
        JsonNode payload = new JsonMapper().readTree(sent.value());
        assertThat(payload.path("action").asString()).isEqualTo("insight_group.insurance_report.download");
        assertThat(payload.path("actorId").asString()).isEqualTo(USER_ID);
        assertThat(payload.path("tenantId").asString()).isEqualTo(TENANT_ID);
        assertThat(payload.path("targetType").asString()).isEqualTo("INSIGHT_GROUP");
        assertThat(payload.path("targetId").asString()).isEqualTo(INCIDENT_ID);
        assertThat(payload.path("outcome").asString()).isEqualTo("SUCCESS");
        assertThat(payload.path("correlationId").asString()).isEqualTo("request-1");
        assertThat(payload.path("occurredAt").asLong()).isEqualTo(requestTime.toEpochMilli());
        verifyNoInteractions(unsentRepository);
    }

    @Test
    @Execution(ExecutionMode.CONCURRENT)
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
    @Execution(ExecutionMode.CONCURRENT)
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

    private AuditRecorder recorderTo(String topic) {
        AuditKafkaProducer producer = producerTo(KAFKA.getBootstrapServers(), topic);
        AuditTenantResolver tenantResolver = new AuditTenantResolver(() -> TENANT_ID, "super-tenant", true);
        AuditTargetRegistry targets = new AuditTargetRegistry(List.of());
        AuditClock clock = new AuditClock();
        AuditEventWriter writer = new AuditEventWriter(producer, mock(UserRepository.class), mock(MachineRepository.class),
                mock(AuditTargetRepository.class), tenantResolver, targets, new AuditEventMapperImpl(), clock);
        return new AuditRecorder(mock(ApiKeyRepository.class), tenantResolver, mock(AuditOutcomeResolver.class),
                writer, clock, true);
    }

    private AuditKafkaProducer producerTo(String bootstrapServers, String topic) {
        AuditKafkaAutoConfiguration kafka = new AuditKafkaAutoConfiguration();
        producerFactory = kafka.auditKafkaProducerFactory(bootstrapServers);
        ((DefaultKafkaProducerFactory<?, ?>) producerFactory).setPhysicalCloseTimeout(PRODUCER_CLOSE_TIMEOUT_SECONDS);
        KafkaTemplate<String, String> template = kafka.auditKafkaTemplate(producerFactory);
        AuditEventMessageMapperImpl messageMapper = new AuditEventMessageMapperImpl();
        ReflectionTestUtils.setField(messageMapper, "documentConverter", new AuditDocumentConverter(mongoConverter()));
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
