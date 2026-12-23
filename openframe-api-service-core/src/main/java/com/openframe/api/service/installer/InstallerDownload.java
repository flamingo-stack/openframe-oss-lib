package com.openframe.api.service.installer;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InstallerDownload {

    private String installCodeId;
    private String fileName;
    @ToString.Exclude
    private byte[] content;
}
