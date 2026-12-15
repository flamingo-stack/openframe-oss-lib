package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

import java.util.List;

// One update with the latest install of it on each device that installed it, grouped by the database.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateDeviceInstalls {

    @Id
    private String identifier;
    private String title;
    // Only the fields the tenant summary reads.
    private List<OsUpdateStability> devices;
}
