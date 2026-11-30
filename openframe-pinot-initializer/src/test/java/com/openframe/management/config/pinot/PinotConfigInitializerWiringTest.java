package com.openframe.management.config.pinot;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

// The class has a second, package-private constructor for tests; Spring must still pick the public one.
class PinotConfigInitializerWiringTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PinotConfigInitializer.class, OssPinotTables.class)
            .withPropertyValues("pinot.controller.url=http://pinot-controller:9000", "pinot.config.enabled=false");

    @Test
    void context_createsTheInitializerThroughItsPublicConstructor() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PinotConfigInitializer.class);
        });
    }

    @Test
    void context_registersTheOssTablesAsDefinitions() {
        contextRunner.run(context -> {
            Map<String, PinotConfig> definitions = context.getBeansOfType(PinotConfig.class);
            List<String> names = definitions.values().stream().map(PinotConfig::getName).toList();

            assertThat(names).containsExactlyInAnyOrder("devices", "logs");
        });
    }

    @Test
    void context_auditOn_registersTheAuditEventsTable() {
        contextRunner.withPropertyValues("openframe.audit.enabled=true").run(context ->
                assertThat(context).hasBean("auditEventsPinotTable"));
    }

    @Test
    void context_auditOff_registersNoAuditEventsTable() {
        contextRunner.withPropertyValues("openframe.audit.enabled=false").run(context ->
                assertThat(context).doesNotHaveBean("auditEventsPinotTable"));
    }
}
