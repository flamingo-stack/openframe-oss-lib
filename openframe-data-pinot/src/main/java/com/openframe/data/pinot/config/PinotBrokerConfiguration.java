package com.openframe.data.pinot.config;

import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import java.util.Properties;

/** Shares the broker connection across Pinot readers. */
@ConditionalOnProperty(name = "pinot.broker.url")
public class PinotBrokerConfiguration {

    private static final String BROKER_LIST_PROPERTY = "brokerList";

    @Bean
    public Connection pinotBrokerConnection(@Value("${pinot.broker.url}") String brokerUrl) {
        Properties properties = new Properties();
        properties.setProperty(BROKER_LIST_PROPERTY, brokerUrl);
        return ConnectionFactory.fromProperties(properties);
    }
}
