package com.openframe.pinot.config;

import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.pinot.config.PinotAuditReaderConfiguration;
import com.openframe.data.pinot.config.PinotProperties;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.pinot.repository.PinotDeviceRepository;
import com.openframe.data.pinot.repository.PinotLogRepository;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class PinotConfigurationTest {

    private static final String BROKER_PROPERTY = "pinot.broker.url=127.0.0.1:8099";
    private static final String CONTROLLER_PROPERTY = "pinot.controller.url=127.0.0.1:9000";
    private static final String AUDIT_TABLE_PROPERTY = "pinot.tables.audit-events.name=qaaudit_events";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner();

    private MockedStatic<ConnectionFactory> connectionFactory;

    @BeforeEach
    void stubPinotConnections() {
        Connection broker = mock(Connection.class);
        Connection controller = mock(Connection.class);
        connectionFactory = mockStatic(ConnectionFactory.class);
        connectionFactory.when(() -> ConnectionFactory.fromProperties(any(Properties.class))).thenReturn(broker);
        connectionFactory.when(() -> ConnectionFactory.fromHostList(anyString())).thenReturn(controller);
    }

    @AfterEach
    void closePinotFactoryMock() {
        connectionFactory.close();
    }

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
            Properties brokerProperties = new Properties();
            brokerProperties.setProperty("brokerList", "127.0.0.1:8099");
            connectionFactory.verify(() -> ConnectionFactory.fromProperties(brokerProperties));
            connectionFactory.verify(() -> ConnectionFactory.fromHostList("127.0.0.1:9000"));
        });
    }

    @Test
    void defaultConfiguration_withoutControllerUrl_failsWhenControllerIsEnabled() {
        // setup
        ApplicationContextRunner configured = contextRunner
                .withUserConfiguration(DefaultPinotScan.class)
                .withPropertyValues(BROKER_PROPERTY)
                .withBean(ClientVersionThreshold.class, () -> mock(ClientVersionThreshold.class));

        // execution
        configured.run(context -> {
            // verifications
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage("pinot.controller.url must be configured");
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
            PinotProperties properties = context.getBean(PinotProperties.class);
            assertThat(properties.getController()).isNull();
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
                    .hasSingleBean(PinotProperties.class)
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
