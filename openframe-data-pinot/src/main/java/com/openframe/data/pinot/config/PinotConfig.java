package com.openframe.data.pinot.config;

import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.util.Assert;

/** Allows broker-only applications to skip creating the controller connection. */
@Configuration(proxyBeanMethods = false)
@Import(PinotBrokerConfiguration.class)
@EnableConfigurationProperties(PinotProperties.class)
public class PinotConfig {

    @Bean
    @ConditionalOnProperty(name = "pinot.controller.enabled", havingValue = "true", matchIfMissing = true)
    public Connection pinotControllerConnection(PinotProperties pinotProperties) {
        String controllerUrl = pinotProperties.getController().getUrl();
        Assert.hasText(controllerUrl, "pinot.controller.url must be configured");
        return ConnectionFactory.fromHostList(controllerUrl);
    }
}
