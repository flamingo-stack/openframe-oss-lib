package com.openframe.pinot.config;

import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.pinot.config.PinotAuditReaderConfiguration;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.pinot.repository.PinotDeviceRepository;
import com.openframe.data.pinot.repository.PinotLogRepository;
import org.apache.pinot.client.Connection;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PinotConfigurationTest {

    private static final String BROKER_PROPERTY = "pinot.broker.url=127.0.0.1:8099";
    private static final String CONTROLLER_PROPERTY = "pinot.controller.url=127.0.0.1:9000";
    private static final String AUDIT_TABLE_PROPERTY = "pinot.tables.audit-events.name=qaaudit_events";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner();

    @Test
    void defaultConfiguration_withExistingProperties_registersFullClient() {
        // setup
        ApplicationContextRunner configured = contextRunner
                .withUserConfiguration(DefaultPinotScan.class)
                .withPropertyValues(BROKER_PROPERTY, CONTROLLER_PROPERTY, AUDIT_TABLE_PROPERTY)
                .withBean(ClientVersionThreshold.class, () -> mock(ClientVersionThreshold.class));

        // execution
        configured.run(context -> {
            // verifications
            assertThat(context).hasNotFailed()
                    .hasSingleBean(PinotAuditEventRepository.class)
                    .hasSingleBean(PinotDeviceRepository.class)
                    .hasSingleBean(PinotLogRepository.class)
                    .hasBean("pinotBrokerConnection")
                    .hasBean("pinotControllerConnection");
        });
    }

    @Test
    void auditReader_importOnly_registersOnlyTheAuditClient() {
        // setup
        ApplicationContextRunner configured = contextRunner
                .withUserConfiguration(PinotAuditReaderConfiguration.class)
                .withPropertyValues(BROKER_PROPERTY, AUDIT_TABLE_PROPERTY);

        // execution
        configured.run(context -> {
            // verifications
            assertThat(context).hasNotFailed()
                    .hasSingleBean(PinotAuditEventRepository.class)
                    .hasSingleBean(Connection.class)
                    .doesNotHaveBean("pinotControllerConnection")
                    .doesNotHaveBean(PinotDeviceRepository.class)
                    .doesNotHaveBean(PinotLogRepository.class);
        });
    }

    @Test
    void auditReader_withDefaultScanAndControllerDisabled_sharesTheBroker() {
        // setup
        ApplicationContextRunner configured = contextRunner
                .withUserConfiguration(DefaultPinotScan.class, ExplicitAuditImport.class)
                .withPropertyValues(BROKER_PROPERTY, AUDIT_TABLE_PROPERTY, "pinot.controller.enabled=false")
                .withBean(ClientVersionThreshold.class, () -> mock(ClientVersionThreshold.class));

        // execution
        configured.run(context -> {
            // verifications
            assertThat(context).hasNotFailed()
                    .hasSingleBean(PinotAuditEventRepository.class)
                    .hasSingleBean(PinotDeviceRepository.class)
                    .hasSingleBean(PinotLogRepository.class)
                    .hasSingleBean(Connection.class)
                    .hasBean("pinotBrokerConnection")
                    .doesNotHaveBean("pinotControllerConnection");
        });
    }

    @Test
    void auditReader_withoutAuditTable_startsWithoutAnyPinotClient() {
        // setup
        ApplicationContextRunner configured = contextRunner
                .withUserConfiguration(PinotAuditReaderConfiguration.class)
                .withPropertyValues(BROKER_PROPERTY);

        // execution
        configured.run(context -> {
            // verifications
            assertThat(context).hasNotFailed()
                    .doesNotHaveBean(Connection.class)
                    .doesNotHaveBean(PinotAuditEventRepository.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan("com.openframe.data.pinot")
    static class DefaultPinotScan {
    }

    @Configuration(proxyBeanMethods = false)
    @Import(PinotAuditReaderConfiguration.class)
    static class ExplicitAuditImport {
    }
}
