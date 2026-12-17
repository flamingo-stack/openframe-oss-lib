package com.openframe.client.service.rmm.osupdate;

import lombok.Value;

import java.time.Instant;

@Value
public class DeviceOsAppCrash {

    Instant at;
    // Null = Windows names no program.
    String program;
}
