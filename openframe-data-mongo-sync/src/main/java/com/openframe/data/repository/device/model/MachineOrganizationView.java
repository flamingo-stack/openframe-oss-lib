package com.openframe.data.repository.device.model;

import com.openframe.data.document.device.DeviceStatus;

public interface MachineOrganizationView {

    String getMachineId();

    String getOrganizationId();

    DeviceStatus getStatus();
}
