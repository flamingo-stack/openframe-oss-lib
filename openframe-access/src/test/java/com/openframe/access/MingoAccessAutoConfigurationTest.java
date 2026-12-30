package com.openframe.access;

import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MingoAccessAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AccessAutoConfiguration.class, MingoAccessAutoConfiguration.class));

    @Test
    void modeOff_mingoAccessWithoutTheResolver() {
        // execution & verifications
        runner.run(context -> {
            assertThat(context).hasSingleBean(MingoAccess.class);
            assertThat(context).doesNotHaveBean(AccessResolver.class);
        });
    }

    @Test
    void modeEnforce_mingoAccessOnTheStore() {
        // execution & verifications
        runner.withPropertyValues("openframe.access.mode=enforce")
                .withBean(UserRepository.class, () -> mock(UserRepository.class))
                .withBean(ApiKeyRepository.class, () -> mock(ApiKeyRepository.class))
                .withBean(RoleRepository.class, () -> mock(RoleRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(MingoAccess.class);
                    assertThat(context).hasSingleBean(TokenAccess.class);
                });
    }

    @Test
    void modeEnforceWithoutTheResolver_noMingoAccess_soItsUserFailsAtStartup() {
        // execution & verifications
        runner.withPropertyValues("openframe.access.mode=enforce")
                .run(context -> assertThat(context).doesNotHaveBean(MingoAccess.class));
    }

    @Test
    void blankMode_isOff() {
        // execution & verifications
        runner.withPropertyValues("openframe.access.mode= ")
                .run(context -> {
                    assertThat(context).hasSingleBean(MingoAccess.class);
                    assertThat(context).doesNotHaveBean(AccessResolver.class);
                });
    }
}
