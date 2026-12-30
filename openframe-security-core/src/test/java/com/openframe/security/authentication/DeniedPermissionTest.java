package com.openframe.security.authentication;

import org.junit.jupiter.api.Test;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.authorization.ExpressionAuthorizationDecision;

import static org.assertj.core.api.Assertions.assertThat;

class DeniedPermissionTest {

    @Test
    void ofExpression_onePermission_named() {
        assertThat(DeniedPermission.ofExpression("hasAuthority('DEVICES_MANAGE')")).contains("DEVICES_MANAGE");
        assertThat(DeniedPermission.ofExpression("hasAnyAuthority('DEVICE', 'FAE', 'SETTINGS_VIEW')"))
                .contains("SETTINGS_VIEW");
    }

    @Test
    void ofExpression_noSinglePermission_none() {
        assertThat(DeniedPermission.ofExpression("hasAuthority('OWNER')")).isEmpty();
        assertThat(DeniedPermission.ofExpression("hasAnyAuthority('DEVICES_VIEW', 'TICKETS_VIEW')")).isEmpty();
        assertThat(DeniedPermission.ofExpression("@grantRules.canInvite(#input.access, authentication)")).isEmpty();
        assertThat(DeniedPermission.ofExpression("hasAuthority('DEVICES_VIEW') and @x.y(authentication)")).isEmpty();
        assertThat(DeniedPermission.ofExpression(null)).isEmpty();
    }

    @Test
    void of_readsTheRefusedExpression() {
        ExpressionAuthorizationDecision decision = new ExpressionAuthorizationDecision(false,
                new SpelExpressionParser().parseExpression("hasAuthority('TICKETS_MANAGE')"));

        assertThat(DeniedPermission.of(new AuthorizationDeniedException("denied", decision))).contains("TICKETS_MANAGE");
        assertThat(DeniedPermission.of(new AuthorizationDeniedException("denied", new AuthorizationDecision(false))))
                .isEmpty();
    }
}
