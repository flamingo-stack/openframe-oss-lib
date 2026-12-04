package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateIncidentSettings {

    private boolean createIncident;

    // Read only while createIncident is true.
    private OsUpdateIncidentSeverity severity;

    private boolean createTicket;
}
