package com.openframe.data.pinot.config;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Binds the Pinot addresses used by applications and audit readers. */
@Getter
@RequiredArgsConstructor
@ConfigurationProperties("pinot")
public class PinotProperties {

    private final Endpoint broker;
    private final Endpoint controller;

    @Getter
    @RequiredArgsConstructor
    public static class Endpoint {

        private final String url;
    }
}
