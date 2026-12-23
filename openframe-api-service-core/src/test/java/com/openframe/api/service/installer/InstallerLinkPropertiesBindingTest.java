package com.openframe.api.service.installer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class InstallerLinkPropertiesBindingTest {

    private static final String PREFIX = "openframe.installer.link.";

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.register(ConfigurationPropertiesAutoConfiguration.class, InstallerLinkProperties.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void bind_allKeysConfigured_everyFieldBound() {
        // setup
        TestPropertyValues.of(
                PREFIX + "per-ip-limit=12",
                PREFIX + "window=2m",
                PREFIX + "email-daily-limit=7",
                PREFIX + "email-template-id=123456789"
        ).applyTo(context);

        // execution
        context.refresh();
        InstallerLinkProperties properties = context.getBean(InstallerLinkProperties.class);

        // verifications
        assertThat(properties)
                .extracting(InstallerLinkProperties::getPerIpLimit, InstallerLinkProperties::getWindow,
                        InstallerLinkProperties::getEmailDailyLimit, InstallerLinkProperties::getEmailTemplateId)
                .containsExactly(12, Duration.ofMinutes(2), 7, "123456789");
    }

    @Test
    void bind_nothingConfigured_defaultsKept() {
        // setup

        // execution
        context.refresh();
        InstallerLinkProperties properties = context.getBean(InstallerLinkProperties.class);

        // verifications
        assertThat(properties)
                .extracting(InstallerLinkProperties::getPerIpLimit, InstallerLinkProperties::getWindow,
                        InstallerLinkProperties::getEmailDailyLimit, InstallerLinkProperties::getEmailTemplateId)
                .containsExactly(30, Duration.ofMinutes(1), 50, null);
    }
}
