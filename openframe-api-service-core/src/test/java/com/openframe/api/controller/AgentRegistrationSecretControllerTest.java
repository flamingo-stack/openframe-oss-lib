package com.openframe.api.controller;

import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who may call each registration secret endpoint: Add Device reads the active secret with Devices Manage, the
 * history and a new secret stay Settings Manage.
 */
class AgentRegistrationSecretControllerTest {

    @Test
    void getActiveSecret_callerRule_devicesManage() throws NoSuchMethodException {
        // setup

        // execution
        String permission = ruleOf("getActiveSecret");

        // verifications
        assertThat(permission).isEqualTo(Permissions.DEVICES_MANAGE);
    }

    @Test
    void getAllSecrets_callerRule_settingsManage() throws NoSuchMethodException {
        // setup

        // execution
        String permission = ruleOf("getAllSecrets");

        // verifications
        assertThat(permission).isEqualTo(Permissions.SETTINGS_MANAGE);
    }

    @Test
    void generateNewSecret_callerRule_settingsManage() throws NoSuchMethodException {
        // setup

        // execution
        String permission = ruleOf("generateNewSecret");

        // verifications
        assertThat(permission).isEqualTo(Permissions.SETTINGS_MANAGE);
    }

    @Test
    void controller_noClassRule_eachMethodDeclaresItsOwn() {
        // setup

        // execution
        RequiresPermission rule = AgentRegistrationSecretController.class.getAnnotation(RequiresPermission.class);

        // verifications
        assertThat(rule).isNull();
    }

    private static String ruleOf(String method) throws NoSuchMethodException {
        RequiresPermission rule = AgentRegistrationSecretController.class.getMethod(method)
                .getAnnotation(RequiresPermission.class);
        assertThat(rule).isNotNull();
        return rule.value();
    }
}
