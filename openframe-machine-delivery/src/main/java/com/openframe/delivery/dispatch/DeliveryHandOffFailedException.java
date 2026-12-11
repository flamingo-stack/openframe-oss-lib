package com.openframe.delivery.dispatch;

import lombok.Getter;

import java.util.List;

// a hand-off of many commands where some did not leave: the commands of the machines not named here did
@Getter
public class DeliveryHandOffFailedException extends RuntimeException {

    private final List<String> machineIds;

    public DeliveryHandOffFailedException(List<String> machineIds, Throwable cause) {
        super("Delivery hand-off failed: some commands did not leave", cause);
        this.machineIds = machineIds;
    }
}
