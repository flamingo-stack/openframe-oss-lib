package com.openframe.notification.support;

import com.openframe.data.document.TenantScoped;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.notification.NotificationRepository;
import com.openframe.data.repository.notification.impl.CustomNotificationReadStateRepositoryImpl;
import com.openframe.data.repository.notification.impl.CustomNotificationRepositoryImpl;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.config.DeliveryAutoConfiguration;
import com.openframe.notification.readstate.NotificationReadStateMapperImpl;
import com.openframe.notification.readstate.NotificationReadStateService;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.config.EnableMongoAuditing;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.mapping.event.BeforeConvertCallback;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

@SpringBootConfiguration
@EnableAutoConfiguration(exclude = DeliveryAutoConfiguration.class)
@EnableMongoAuditing
@EnableMongoRepositories(basePackageClasses = NotificationRepository.class)
@Import({
        CustomNotificationRepositoryImpl.class,
        CustomNotificationReadStateRepositoryImpl.class,
        NotificationReadStateMapperImpl.class,
        NotificationReadStateService.class
})
public class ReadStateIntegrationTestApplication {

    private static final String TENANT = "tenant-1";

    @Bean
    TenantIdProvider tenantIdProvider() {
        return () -> TENANT;
    }

    @Bean
    @Primary
    TenantAwareMongoTemplate mongoTemplate(MongoDatabaseFactory databaseFactory, MongoConverter converter,
                                           TenantIdProvider tenantIdProvider) {
        return new TenantAwareMongoTemplate(databaseFactory, converter, tenantIdProvider);
    }

    @Bean
    BeforeConvertCallback<TenantScoped> tenantStamp() {
        return (document, collection) -> {
            document.setTenantId(TENANT);
            return document;
        };
    }
}
