package com.openframe.data.nats.rmm.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

// What the user of a device did with the restart notice.
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class OsUpdateRestartStatusMessage {

    public static final String STREAM = "OS_UPDATE_RESTART_STATUS";
    public static final String SUBJECT_FILTER = "machine.*.os-update.restart-status";

    // The install command after which the notice was first shown, or the restart command the notice came from.
    private String requestId;

    // Null = absent, or a value the backend does not know yet.
    @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
    private State state;

    public enum State {
        // The notice is shown.
        ASKED,
        // The user chose Later.
        POSTPONED,
        // The restart starts: the user chose Restart now, or a countdown ended.
        RESTARTING
    }
}
