package com.openframe.data.repository.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

// WARNING: one row per build and product name, so a product name comes once per build it runs on: add the rows
// of a name up.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsVersionProductNameCount {

    // Null = the devices reported no product name.
    private String osProductName;
    private long deviceCount;
}
