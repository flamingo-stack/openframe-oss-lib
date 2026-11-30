package com.openframe.data.repository.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateOptionCount {

    // The key the aggregation groups by. Null = the updates that have no value.
    @Id
    private String value;
    private long updateCount;
}
