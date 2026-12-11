package com.openframe.data.pinot.config;

import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.util.Assert;

import java.util.Properties;

/** Shares the broker connection across Pinot readers. */
@ConditionalOnProperty(name = "pinot.broker.url")
@EnableConfigurationProperties(PinotProperties.class)
public class PinotBrokerConfiguration {

    private static final String BROKER_LIST_PROPERTY = "brokerList";

    @Bean
    public Connection pinotBrokerConnection(PinotProperties pinotProperties) {
        String brokerUrl = pinotProperties.getBroker().getUrl();
        Assert.hasText(brokerUrl, "pinot.broker.url must be configured");
        Properties properties = new Properties();
        properties.setProperty(BROKER_LIST_PROPERTY, brokerUrl);
        return ConnectionFactory.fromProperties(properties);
    }
}
