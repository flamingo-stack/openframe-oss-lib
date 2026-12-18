package com.openframe.data.nats.rmm.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

// What the user of a device did with the restart prompt.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class OsUpdateRestartStatusMessage {

    public static final String STREAM = "OS_UPDATE_RESTART_STATUS";
    public static final String SUBJECT_FILTER = "machine.*.os-update.restart-status";

    // The install command after which the prompt was first shown, or the restart command the prompt came from.
    private String requestId;

    // Null = absent, or a value the backend does not know yet.
    @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
    private State state;

    public enum State {
        // The prompt is shown.
        ASKED,
        // The user chose Later, or closed the prompt without an answer.
        POSTPONED,
        // The user chose Restart now: the backend answers with a FORCE restart.
        RESTART_NOW,
        // The agent gave up a FORCE restart it kept while it was busy; requestId is that restart's.
        DROPPED
    }
}
