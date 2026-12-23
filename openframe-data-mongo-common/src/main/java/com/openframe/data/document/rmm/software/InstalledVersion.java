package com.openframe.data.document.rmm.software;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class InstalledVersion {

    private Long softwareId;
    private String version;
    private String vendor;
    private String arpKey;
    private String packageFamilyName;
    private Boolean systemComponent;
    private String installerType;
    private String wingetId;
    private List<String> vulnerabilities;
}
