package com.openframe.client.service.rmm;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@Getter
@ToString
@EqualsAndHashCode
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BootstrapDispatch {

    private static final BootstrapDispatch NOT_RUNNING = new BootstrapDispatch(null);

    private final String executionId;

    public static BootstrapDispatch running(String executionId) {
        return new BootstrapDispatch(executionId);
    }

    public static BootstrapDispatch notRunning() {
        return NOT_RUNNING;
    }

    public boolean isRunning() {
        return executionId != null;
    }
}
