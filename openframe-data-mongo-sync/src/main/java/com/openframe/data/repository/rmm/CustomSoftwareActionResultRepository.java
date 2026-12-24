package com.openframe.data.repository.rmm;

import com.openframe.data.document.rmm.software.SoftwareActionResult;

import java.util.Collection;

public interface CustomSoftwareActionResultRepository {

    void addMachines(SoftwareActionResult onInsert, Collection<String> machineIds, Collection<String> organizationIds);
}
