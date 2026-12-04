package com.openframe.data.repository.rmm.osupdate;

import lombok.Value;

@Value
public class OsUpdateSort {

    // A field OsUpdateRepository.isSortableField accepts.
    String field;
    boolean ascending;
}
