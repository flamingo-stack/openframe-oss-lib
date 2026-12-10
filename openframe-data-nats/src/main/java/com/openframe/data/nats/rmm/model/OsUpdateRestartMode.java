package com.openframe.data.nats.rmm.model;

public enum OsUpdateRestartMode {
    // The prompt with Restart now and Later.
    ASK,
    // The countdown alone, then the restart: no Later.
    FORCE
}
