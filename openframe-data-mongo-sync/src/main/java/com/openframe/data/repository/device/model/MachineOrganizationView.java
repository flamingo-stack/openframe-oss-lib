package com.openframe.data.repository.device.model;

/** Identifies a device and the customer it belongs to. */
public interface MachineOrganizationView extends MachineIdView {

    String getOrganizationId();
}
