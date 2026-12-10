package com.openframe.data.pinot.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Binds the Pinot addresses used by applications and audit readers. */
@Getter
@ConfigurationProperties("pinot")
public class PinotProperties {

    private final Endpoint broker = new Endpoint();
    private final Endpoint controller = new Endpoint();

    @Getter
    @Setter
    public static class Endpoint {

        private String url;
    }
}
