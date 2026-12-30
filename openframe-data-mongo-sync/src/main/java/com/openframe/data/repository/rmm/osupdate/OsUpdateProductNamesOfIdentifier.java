package com.openframe.data.repository.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateProductNamesOfIdentifier {

    // The key the aggregation groups by.
    @Id
    private String identifier;
    private List<String> osProductNames;
}
