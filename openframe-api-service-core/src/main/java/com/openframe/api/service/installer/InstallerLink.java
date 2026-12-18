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
public class InstallerLink {

    @ToString.Exclude
    private String link;
    private boolean emailed;
}
