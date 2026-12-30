package com.openframe.core.installer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

class InstallerNamePolicyPropertiesBindingTest {

    private static final String PREFIX = "openframe.installer.name-policy.";

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.register(ConfigurationPropertiesAutoConfiguration.class, InstallerNamePolicyProperties.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void bind_bothListsConfigured_bothBound() {
        // setup
        TestPropertyValues.of(
                PREFIX + "brands[0]=microsoft",
                PREFIX + "brands[1]=geek squad",
                PREFIX + "allowed-tenant-ids[0]=tenant-1",
                PREFIX + "allowed-tenant-ids[1]=tenant-2"
        ).applyTo(context);

        // execution
        context.refresh();
        InstallerNamePolicyProperties properties = context.getBean(InstallerNamePolicyProperties.class);

        // verifications
        assertThat(properties.getBrands()).containsExactly("microsoft", "geek squad");
        assertThat(properties.getAllowedTenantIds()).containsExactly("tenant-1", "tenant-2");
    }

    @Test
    void bind_nothingConfigured_bothListsEmpty() {
        // setup
        TestPropertyValues.empty().applyTo(context);

        // execution
        context.refresh();
        InstallerNamePolicyProperties properties = context.getBean(InstallerNamePolicyProperties.class);

        // verifications
        assertThat(properties.getBrands()).isEmpty();
        assertThat(properties.getAllowedTenantIds()).isEmpty();
    }
}
