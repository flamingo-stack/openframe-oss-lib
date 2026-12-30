package com.openframe.gateway.config.ws;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum CloseReason {
    JWT_EXPIRY("JWT expiry"),
    SESSION_CAP("remote session cap"),
    REMOTE_SIDE("closed by MeshCentral or the device"),
    PAGE_CLOSED("closed from the technician's page"),
    TECHNICIAN_LOST("connection to the technician lost, or the session was ended"),
    MESHCENTRAL_LOST("connection to MeshCentral lost");

    private final String label;
}
