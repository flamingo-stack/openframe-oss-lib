package com.openframe.api.service.mdm;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.mdm.MdmDeviceEvent;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import org.springframework.stereotype.Service;

@Service
public class MdmDeviceEventService {

    public GenericQueryResult<MdmDeviceEvent> events(String machineId, CursorPaginationCriteria pagination) {
        throw new UnsupportedOperationException("mdmDeviceEvents is not implemented yet");
    }
}
