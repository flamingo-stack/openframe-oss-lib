package com.openframe.data.document.fleet.software;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A row of Fleet's {@code software_cve}: a vulnerability of one software version, shared by all tenants. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "fleet_software_cves")
public class FleetSoftwareCve {

    public static final String SOFTWARE_ID = "softwareId";

    @Id
    private Long id;

    private Long softwareId;

    private String cve;

    // Fleet's numeric code of the feed that reported the CVE
    private Integer source;

    private String resolvedInVersion;
}
