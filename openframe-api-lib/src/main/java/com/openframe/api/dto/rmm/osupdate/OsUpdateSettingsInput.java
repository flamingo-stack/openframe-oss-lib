package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateSettingsInput {

    // Null keeps the stored value.
    private Boolean addNewDevicesAutomatically;

    // Null keeps the stored ones.
    private OsUpdateIncidentSettings incidentDefaults;
}
