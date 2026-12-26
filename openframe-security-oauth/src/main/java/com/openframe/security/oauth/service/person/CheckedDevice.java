package com.openframe.security.oauth.service.person;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@Getter
@ToString
@AllArgsConstructor
@EqualsAndHashCode
public class CheckedDevice {

    private final String tenantId;
    private final String machineId;
}
