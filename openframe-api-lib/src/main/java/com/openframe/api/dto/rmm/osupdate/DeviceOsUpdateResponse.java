package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

// One update on one device as it is now: pending, failed, waiting for a restart or installed. Not an entry of the
// install history (DeviceOsUpdateHistoryEntryResponse has every attempt) and not only a pending update
// (DeviceOsPendingUpdateResponse).
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceOsUpdateResponse {

    private String machineId;
    private String identifier;
    // Null = the updates of the tenant do not have it: the device installed it without reporting it as pending.
    private OsUpdateResponse osUpdate;
    // Of osUpdate, else as the install history of the device names it. Null = neither names it.
    private String title;
    // Of osUpdate, else read from the title. Empty = neither names a KB article.
    private List<String> kbArticleIds;
    private OsUpdateOnDeviceStatus status;
    private Instant pendingSince;
    private Instant installedAt;
    private Instant lastInstallFailedAt;
    private String lastInstallErrorCode;
    private int failedInstallCount;
    // Null = not of a page.
    private String cursor;
}
