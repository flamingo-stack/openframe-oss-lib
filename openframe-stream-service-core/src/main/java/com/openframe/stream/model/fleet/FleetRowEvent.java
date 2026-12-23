package com.openframe.stream.model.fleet;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class FleetRowEvent<T> {

    private final FleetRowOperation operation;
    private final T before;
    private final T after;

    public T getRow() {
        return isDelete() ? before : after;
    }

    public boolean isDelete() {
        return operation == FleetRowOperation.DELETE;
    }
}
