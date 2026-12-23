package com.openframe.stream.handler.software.mirror;

import com.openframe.data.repository.fleet.software.FleetSoftwareMirrorRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.mongodb.core.MongoOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FleetSoftwareMirrorContextTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(FleetSoftwareMirrorRepository.class, () -> mock(FleetSoftwareMirrorRepository.class))
            .withBean(MongoOperations.class, () -> mock(MongoOperations.class, Answers.RETURNS_DEEP_STUBS))
            .withUserConfiguration(FleetSoftwareMirrorWriter.class, FleetSoftwareMirrorIndexInitializer.class);

    @Test
    void context_flagNotSet_createsNothing() {
        runner.run(context -> assertThat(context)
                .doesNotHaveBean(FleetSoftwareMirrorWriter.class)
                .doesNotHaveBean(FleetSoftwareMirrorIndexInitializer.class));
    }

    @Test
    void context_flagOn_createsTheWriterAndTheIndexes() {
        runner.withPropertyValues("openframe.fleet.software-mirror.enabled=true").run(context -> assertThat(context)
                .hasSingleBean(FleetSoftwareMirrorWriter.class)
                .hasSingleBean(FleetSoftwareMirrorIndexInitializer.class));
    }
}
