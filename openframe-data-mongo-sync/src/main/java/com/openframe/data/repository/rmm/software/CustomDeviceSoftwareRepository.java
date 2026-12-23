package com.openframe.data.repository.rmm.software;

import com.openframe.data.document.rmm.software.DeviceSoftware;

import java.util.List;

public interface CustomDeviceSoftwareRepository {

    void upsertByTitle(List<DeviceSoftware> rows);
}
