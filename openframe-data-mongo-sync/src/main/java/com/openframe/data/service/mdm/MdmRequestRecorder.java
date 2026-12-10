package com.openframe.data.service.mdm;

import com.openframe.data.document.device.MdmRequest;
import com.openframe.data.service.machine.MachineWriteResult;

import java.time.Instant;

public interface MdmRequestRecorder<R extends MdmRequest> {

    MachineWriteResult recordRequested(String machineId, R request, Instant stillInFlightSince);

    void takeBack(MachineWriteResult started);
}
