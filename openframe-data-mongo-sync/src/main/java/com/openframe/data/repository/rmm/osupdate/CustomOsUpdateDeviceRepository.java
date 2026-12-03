package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateDevice;

import java.util.List;

public interface CustomOsUpdateDeviceRepository {

    // Devices that have no value in the sort field come last, whatever the direction.
    List<OsUpdateDevice> findPage(OsUpdate osUpdate, OsUpdateDeviceFilter filter, OsUpdateSort sort, String cursor,
                                  int limit);

    String encodeCursor(OsUpdateDevice osUpdateDevice, OsUpdateSort sort);

    boolean isSortableField(String field);

    OsUpdateSort getDefaultSort();

    // The devices of the filter without its statuses, per status. A status no device has is absent.
    List<OsUpdateDeviceStatusCount> countByStatus(OsUpdate osUpdate, OsUpdateDeviceFilter filter);
}
