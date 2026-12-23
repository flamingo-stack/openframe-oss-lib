package com.openframe.data.pinot.config;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/** Binds the Pinot addresses used by applications and audit readers. */
@Getter
@RequiredArgsConstructor
@ConfigurationProperties("pinot")
public class PinotProperties {

    private final Broker broker;
    private final Endpoint controller;

    @Getter
    public static class Broker {

        private final String url;
        private final Auth auth;

        public Broker(String url, @DefaultValue Auth auth) {
            this.url = url;
            this.auth = auth;
        }
    }

    /** Broker authentication: without an audience no token is sent. */
    @Getter
    public static class Auth {

        private final String audience;
        /** How long startup waits for the first token before it fails. */
        private final Duration startupTimeout;

        public Auth(String audience, @DefaultValue("15s") Duration startupTimeout) {
            this.audience = audience;
            this.startupTimeout = startupTimeout;
        }
    }

    @Getter
    @RequiredArgsConstructor
    public static class Endpoint {

        private final String url;
    }
}
