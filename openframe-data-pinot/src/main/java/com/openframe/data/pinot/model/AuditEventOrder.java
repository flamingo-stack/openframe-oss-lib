package com.openframe.data.pinot.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;

@Getter
@RequiredArgsConstructor
public enum AuditEventOrder {
    NEWEST_FIRST(Sort.Direction.DESC),
    OLDEST_FIRST(Sort.Direction.ASC);

    private final Sort.Direction direction;
}
