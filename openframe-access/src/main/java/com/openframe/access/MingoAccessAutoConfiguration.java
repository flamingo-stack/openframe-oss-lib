package com.openframe.access;

import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessModeOnCondition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * {@link MingoAccess} for a service that runs Mingo tools: on today's token roles while
 * {@code openframe.access.mode} is off, on the store's {@link TokenAccess} otherwise. With the mode on the bean comes
 * only from {@link AccessAutoConfiguration}'s token access, so a service whose resolver did not load has none and fails
 * at startup instead of silently keeping today's rights.
 */
@AutoConfiguration(after = AccessAutoConfiguration.class)
@ConditionalOnClass(name = "com.openframe.security.authentication.AuthPrincipal")
public class MingoAccessAutoConfiguration {

    /** Mode off: no resolver, today's token roles. */
    @Configuration(proxyBeanMethods = false)
    @Conditional(ModeOff.class)
    static class TokenRoles {

        @Bean
        MingoAccess mingoAccess() {
            return new MingoAccess(AccessMode.OFF, null);
        }
    }

    /** Mode shadow or enforce: the store, through the servlet chain's token access. */
    @Configuration(proxyBeanMethods = false)
    @Conditional(AccessModeOnCondition.class)
    @ConditionalOnBean(TokenAccess.class)
    static class Store {

        @Bean
        MingoAccess mingoAccess(TokenAccess tokenAccess, Environment environment) {
            AccessMode mode = AccessMode.parse(environment.getProperty(AccessModeOnCondition.MODE_PROPERTY));
            return new MingoAccess(mode, tokenAccess);
        }
    }

    /** {@code openframe.access.mode} off, blank or missing: the opposite of {@link AccessModeOnCondition}. */
    static class ModeOff implements Condition {

        private final AccessModeOnCondition on = new AccessModeOnCondition();

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !on.matches(context, metadata);
        }
    }
}
