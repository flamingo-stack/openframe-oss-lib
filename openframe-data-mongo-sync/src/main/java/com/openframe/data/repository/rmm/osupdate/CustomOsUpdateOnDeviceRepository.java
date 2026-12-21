package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;

import java.util.Collection;
import java.util.List;

public interface CustomOsUpdateOnDeviceRepository {

    // Devices that have no value in the sort field come last, whatever the direction. lastScanAt is the one of the
    // DeviceOsState of each device.
    List<OsUpdateOnDevice> findPage(OsUpdate osUpdate, OsUpdateDeviceFilter filter, OsUpdateSort sort, String cursor,
                                  int limit);

    // The updates of one device. Statuses null or empty = every status. Updates that have no date come last,
    // whatever the direction.
    List<OsUpdateOnDevice> findPageOfDevice(String tenantId, String machineId,
                                            Collection<OsUpdateOnDeviceStatus> statuses, OsUpdateSort sort,
                                            String cursor, int limit);

    // Of findPage and of findPageOfDevice, by the sort it was given.
    String encodeCursor(OsUpdateOnDevice osUpdateOnDevice, OsUpdateSort sort);

    // Of findPage: by lastScanAt the cursor is of the device's state. deviceOsState null = the device has none.
    String encodeCursor(OsUpdateOnDevice osUpdateOnDevice, DeviceOsState deviceOsState, OsUpdateSort sort);

    boolean isSortableField(String field);

    OsUpdateSort getDefaultSort();

    boolean isSortableFieldOfDevice(String field);

    OsUpdateSort getDefaultSortOfDevice();

    // The product names the devices of each identifier reported, e.g. "Windows 11 Pro". A device that reported none
    // adds nothing; an identifier none of whose devices reported one is absent. Organizations null or empty = every
    // organization.
    List<OsUpdateProductNamesOfIdentifier> findProductNamesByIdentifier(OsPlatform platform,
                                                                        Collection<String> identifiers,
                                                                        Collection<String> organizationIds,
                                                                        String tenantId);
}
