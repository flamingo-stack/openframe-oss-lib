package com.openframe.data.nats.rmm.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRef;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

// WARNING: the agent restarts only while Windows still needs it: a command held for its moment may arrive after
// the user restarted.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class OsUpdateRestartMessage implements DeliveryPayload {

    private DeliveryRef delivery;
    private String requestId;
    private OsUpdateRestartMode mode;
    // With FORCE. Null = the restart starts at once.
    private Integer countdownSeconds;
    // With FORCE: past it the agent drops the command, a device offline at the deadline must not restart once it is
    // back. Null = no limit (sent before the field existed).
    private Instant validUntil;
}
