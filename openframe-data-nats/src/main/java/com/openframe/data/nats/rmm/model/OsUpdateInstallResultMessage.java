package com.openframe.data.nats.rmm.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

// WARNING: one message per update of an OsUpdateInstallMessage, not one per command.
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class OsUpdateInstallResultMessage {

    public static final String STREAM = "OS_UPDATE_INSTALL_RESULT";
    public static final String SUBJECT_FILTER = "machine.*.os-update.install-result";
    // NOT_STARTED because the device's clock is off by more than an hour: it refuses every command until it is set.
    public static final String DEVICE_CLOCK_WRONG = "DEVICE_CLOCK_WRONG";

    private String requestId;
    private String identifier;

    // Null = absent, or a value the backend does not know yet.
    @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
    private Outcome outcome;

    // With FAILED: the device's code, null = it gave none. With NOT_STARTED: WINDOW_PASSED, ANSWER_TIMEOUT or
    // DEVICE_CLOCK_WRONG.
    private String errorCode;

    public enum Outcome {
        INSTALLED,
        RESTART_PENDING,
        FAILED,
        // Nothing was installed by the command, errorCode tells why: the command is over, the update is sent again.
        NOT_STARTED
    }
}
