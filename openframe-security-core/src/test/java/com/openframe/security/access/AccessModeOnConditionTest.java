package com.openframe.security.access;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccessModeOnConditionTest {

    @ParameterizedTest
    @CsvSource(value = {"<unset>,false", "'',false", "' ',false", "off,false", "' OFF ',false",
            "shadow,true", "Shadow,true", "enforce,true", "' ENFORCE ',true"}, nullValues = "<unset>")
    void matchesOnlyShadowAndEnforce(String mode, boolean on) {
        MockEnvironment environment = new MockEnvironment();
        if (mode != null) {
            environment.setProperty(AccessModeOnCondition.MODE_PROPERTY, mode);
        }
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);

        assertThat(new AccessModeOnCondition().matches(context, null)).isEqualTo(on);
    }

    /** The gateway's per-tenant map is the gateway's own: External API and the services stay off without the switch. */
    @Test
    void tenantModes_alone_doNotTurnItOn() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("openframe.access.tenant-modes.tenant-a", "enforce");
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);

        assertThat(new AccessModeOnCondition().matches(context, null)).isFalse();
    }

    @ParameterizedTest
    @CsvSource(value = {"<unset>,false", "'',false", "off,false", "shadow,false", "' Shadow ',false",
            "enforce,true", "' ENFORCE ',true"}, nullValues = "<unset>")
    void enforceCondition_matchesEnforceOnly(String mode, boolean enforce) {
        MockEnvironment environment = new MockEnvironment();
        if (mode != null) {
            environment.setProperty(AccessModeOnCondition.MODE_PROPERTY, mode);
        }
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);

        assertThat(new AccessModeEnforceCondition().matches(context, null)).isEqualTo(enforce);
    }
}
