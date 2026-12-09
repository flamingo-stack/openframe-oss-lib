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

    private String requestId;
    private String identifier;

    // Null = absent, or a value the backend does not know yet.
    @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
    private Outcome outcome;

    // Only with FAILED. Null = the device gave no code.
    private String errorCode;

    public enum Outcome {
        INSTALLED,
        RESTART_PENDING,
        FAILED
    }
}
