package com.openframe.data.nats.rmm.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRef;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

// WARNING: the agent answers DONE on machine.<id>.delivery.result once it has written the command down, not once
// the updates are installed: the outcome of each update is not a result of the delivery.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class OsUpdateInstallMessage implements DeliveryPayload {

    private DeliveryRef delivery;
    private String requestId;
    // OsUpdate.identifier of every update the device has to install by this command.
    private List<String> identifiers;
}
