package com.openframe.data.repository.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

// WARNING: one row per build and product name, so a build comes once per product name on it: add the rows of a
// build up.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsVersionBuildCount {

    private String osBuild;
    private long deviceCount;
}
