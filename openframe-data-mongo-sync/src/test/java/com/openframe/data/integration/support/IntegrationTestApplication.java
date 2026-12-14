package com.openframe.data.integration.support;

import com.openframe.data.config.TenantIsolationAutoConfiguration;
import com.openframe.data.repository.notification.NotificationRepository;
import com.openframe.data.repository.notification.impl.CustomNotificationReadStateRepositoryImpl;
import com.openframe.data.repository.notification.impl.CustomNotificationRepositoryImpl;
import com.openframe.data.repository.notification.impl.CustomNotificationSettingsRepositoryImpl;
import com.openframe.data.service.TenantIdProvider;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.PropertySource;
import org.springframework.data.mongodb.config.EnableMongoAuditing;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

@SpringBootConfiguration
@EnableAutoConfiguration
@EnableMongoAuditing
@EnableMongoRepositories(basePackageClasses = NotificationRepository.class)
@PropertySource("classpath:notification-integration.properties")
@Import({
        TenantIsolationAutoConfiguration.class,
        CustomNotificationRepositoryImpl.class,
        CustomNotificationReadStateRepositoryImpl.class,
        CustomNotificationSettingsRepositoryImpl.class
})
public class IntegrationTestApplication {

    @Bean
    TenantIdProvider tenantIdProvider() {
        return () -> NotificationFixtures.TENANT_ID;
    }
}
