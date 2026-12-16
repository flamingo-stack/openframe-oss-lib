package com.openframe.api.service.installer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class InstallerFilePropertiesBindingTest {

    private static final String PREFIX = "openframe.installer.file.";
    private static final String URL_TEMPLATE =
            "https://{tenantDomain}/v0/api/assets/download?agent=installer&platform={platform}";

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.register(ConfigurationPropertiesAutoConfiguration.class, InstallerFileProperties.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void bind_allKeysConfigured_everyFieldBound() {
        // setup
        TestPropertyValues.of(
                PREFIX + "url-template=" + URL_TEMPLATE,
                PREFIX + "cache-ttl=7m"
        ).applyTo(context);

        // execution
        context.refresh();
        InstallerFileProperties properties = context.getBean(InstallerFileProperties.class);

        // verifications
        assertThat(properties)
                .extracting(InstallerFileProperties::getUrlTemplate, InstallerFileProperties::getCacheTtl)
                .containsExactly(URL_TEMPLATE, Duration.ofMinutes(7));
    }

    @Test
    void bind_nothingConfigured_defaultsKept() {
        // setup

        // execution
        context.refresh();
        InstallerFileProperties properties = context.getBean(InstallerFileProperties.class);

        // verifications
        assertThat(properties)
                .extracting(InstallerFileProperties::getUrlTemplate, InstallerFileProperties::getCacheTtl)
                .containsExactly(null, Duration.ofMinutes(5));
    }
}
