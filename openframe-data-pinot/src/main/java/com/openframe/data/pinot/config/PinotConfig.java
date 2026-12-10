package com.openframe.data.pinot.config;

import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** Allows broker-only applications to skip creating the controller connection. */
@Configuration(proxyBeanMethods = false)
@Import(PinotBrokerConfiguration.class)
public class PinotConfig {

    @Bean
    @ConditionalOnProperty(name = "pinot.controller.enabled", havingValue = "true", matchIfMissing = true)
    public Connection pinotControllerConnection(@Value("${pinot.controller.url}") String controllerUrl) {
        return ConnectionFactory.fromHostList(controllerUrl);
    }
}
