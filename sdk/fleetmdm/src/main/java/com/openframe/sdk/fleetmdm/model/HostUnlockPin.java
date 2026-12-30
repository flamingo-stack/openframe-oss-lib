package com.openframe.sdk.fleetmdm.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.ToString;

@Getter
@ToString
@AllArgsConstructor
public class HostUnlockPin {

    private final long hostId;
    @ToString.Exclude
    private final String pin;
}
