package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;

import java.util.Collection;
import java.util.List;

public interface CustomOsUpdateOnDeviceRepository {

    // Devices that have no value in the sort field come last, whatever the direction.
    List<OsUpdateOnDevice> findPage(OsUpdate osUpdate, OsUpdateDeviceFilter filter, OsUpdateSort sort, String cursor,
                                  int limit);

    String encodeCursor(OsUpdateOnDevice osUpdateOnDevice, OsUpdateSort sort);

    boolean isSortableField(String field);

    OsUpdateSort getDefaultSort();

    // The product names the devices of each identifier reported, e.g. "Windows 11 Pro". A device that reported none
    // adds nothing; an identifier none of whose devices reported one is absent. Organizations null or empty = every
    // organization.
    List<OsUpdateProductNamesOfIdentifier> findProductNamesByIdentifier(OsPlatform platform,
                                                                        Collection<String> identifiers,
                                                                        Collection<String> organizationIds,
                                                                        String tenantId);
}
