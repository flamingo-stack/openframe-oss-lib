package com.openframe.client.service.installer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class InstallerTicketPropertiesBindingTest {

    private static final String PREFIX = "openframe.installer.ticket.";

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.register(ConfigurationPropertiesAutoConfiguration.class, InstallerTicketProperties.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void bind_allKeysConfigured_everyFieldBound() {
        // setup
        TestPropertyValues.of(
                PREFIX + "per-ip-limit=5",
                PREFIX + "per-code-limit=6",
                PREFIX + "window=2m",
                PREFIX + "min-installer-version=1.2.0"
        ).applyTo(context);

        // execution
        context.refresh();
        InstallerTicketProperties properties = context.getBean(InstallerTicketProperties.class);

        // verifications
        assertThat(properties)
                .extracting(InstallerTicketProperties::getPerIpLimit,
                        InstallerTicketProperties::getPerCodeLimit,
                        InstallerTicketProperties::getWindow,
                        InstallerTicketProperties::getMinInstallerVersion)
                .containsExactly(5, 6, Duration.ofMinutes(2), "1.2.0");
    }

    @Test
    void bind_nothingConfigured_defaultsKept() {
        // setup

        // execution
        context.refresh();
        InstallerTicketProperties properties = context.getBean(InstallerTicketProperties.class);

        // verifications
        assertThat(properties)
                .extracting(InstallerTicketProperties::getPerIpLimit,
                        InstallerTicketProperties::getPerCodeLimit,
                        InstallerTicketProperties::getWindow,
                        InstallerTicketProperties::getMinInstallerVersion)
                .containsExactly(30, 30, Duration.ofMinutes(1), null);
    }
}
