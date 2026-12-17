package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

// How many devices installed `togetherIdentifier` in the same go as `identifier`, by their latest install of it.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateInstalledTogetherCount {

    private String identifier;
    private String togetherIdentifier;
    private int deviceCount;
}
