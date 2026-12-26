package com.openframe.gateway.config.ws.nats;

import java.util.stream.Stream;

public final class ClientConnectLines {

    private static final String NATS_WS_1_30_3 = """
            CONNECT {"protocol":1,"version":"1.30.3","lang":"nats.ws","verbose":false,"pedantic":false,\
            "name":"openframe-frontend-app","user":"machine","pass":"","headers":true,"no_responders":true}""";
    private static final String ASYNC_NATS_0_53_1 = """
            CONNECT {"verbose":false,"pedantic":false,"jwt":null,"nkey":null,"sig":null,"name":"openframe-chat",\
            "echo":true,"lang":"rust","version":"0.53.1","protocol":1,"tls_required":false,"user":"machine",\
            "pass":"","auth_token":null,"headers":true,"no_responders":true}""";

    private ClientConnectLines() {
    }

    public static Stream<String> all() {
        return Stream.of(NATS_WS_1_30_3, ASYNC_NATS_0_53_1).map(line -> line + "\r\n");
    }
}
