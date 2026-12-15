package com.openframe.management.service;

import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolApiKey;
import com.openframe.data.document.tool.ToolCredentials;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FleetApiKeyResolverTest {

    @Test
    void apiTokenOf_toolWithAToken_returnsIt() {
        // setup
        IntegratedTool tool = toolWithToken("token-1");

        // execution / verifications
        assertThat(FleetApiKeyResolver.hasApiToken(tool)).isTrue();
        assertThat(FleetApiKeyResolver.apiTokenOf(tool)).isEqualTo("token-1");
    }

    @Test
    void apiTokenOf_blankToken_throws() {
        // setup
        IntegratedTool tool = toolWithToken(" ");

        // execution / verifications
        assertThat(FleetApiKeyResolver.hasApiToken(tool)).isFalse();
        assertThatThrownBy(() -> FleetApiKeyResolver.apiTokenOf(tool))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Fleet API token is not set up");
    }

    @Test
    void apiTokenOf_noCredentials_throws() {
        // setup
        IntegratedTool tool = new IntegratedTool();

        // execution / verifications
        assertThat(FleetApiKeyResolver.hasApiToken(tool)).isFalse();
        assertThatThrownBy(() -> FleetApiKeyResolver.apiTokenOf(tool)).isInstanceOf(IllegalStateException.class);
    }

    private static IntegratedTool toolWithToken(String token) {
        ToolApiKey apiKey = new ToolApiKey();
        apiKey.setKey(token);
        ToolCredentials credentials = new ToolCredentials();
        credentials.setApiKey(apiKey);
        IntegratedTool tool = new IntegratedTool();
        tool.setCredentials(credentials);
        return tool;
    }
}
