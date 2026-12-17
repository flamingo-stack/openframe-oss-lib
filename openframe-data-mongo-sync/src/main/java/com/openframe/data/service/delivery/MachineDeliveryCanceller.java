package com.openframe.data.service.delivery;

// The delivery engine's part of a device that is gone. A service without the engine has none.
public interface MachineDeliveryCanceller {

    void cancelAllOf(String machineId, String reason);
}
