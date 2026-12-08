package com.openframe.delivery.dispatch;

import lombok.Getter;

import java.util.List;

// a hand-off of many commands where some did not leave: the commands of the machines not named here did
@Getter
public class DeliveryHandOffFailedException extends RuntimeException {

    private final List<String> machineIds;

    public DeliveryHandOffFailedException(List<String> machineIds, Throwable cause) {
        super("Delivery hand-off failed, commands that did not leave: " + machineIds.size(), cause);
        this.machineIds = machineIds;
    }
}
