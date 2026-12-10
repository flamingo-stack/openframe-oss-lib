package com.openframe.kafka.config;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

import java.util.Map;

@AutoConfiguration
@ConditionalOnProperty("openframe.audit.kafka.bootstrap-servers")
public class AuditKafkaAutoConfiguration {

    private static final int MAX_BLOCK_MS = 1000;

    @Bean("auditKafkaProducerFactory")
    public ProducerFactory<String, String> auditKafkaProducerFactory(
            @Value("${openframe.audit.kafka.bootstrap-servers}") String bootstrapServers) {
        Map<String, Object> properties = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ProducerConfig.MAX_BLOCK_MS_CONFIG, MAX_BLOCK_MS);
        return new DefaultKafkaProducerFactory<>(properties, new StringSerializer(), new StringSerializer());
    }

    @Bean("auditKafkaTemplate")
    public KafkaTemplate<String, String> auditKafkaTemplate(ProducerFactory<String, String> auditKafkaProducerFactory) {
        return new KafkaTemplate<>(auditKafkaProducerFactory);
    }
}
