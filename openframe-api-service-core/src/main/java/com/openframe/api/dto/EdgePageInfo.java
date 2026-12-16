package com.openframe.api.dto;

import com.openframe.api.dto.shared.PageInfo;
import lombok.experimental.UtilityClass;

import java.util.List;

/** The page info of a connection page: its start and end cursors come from its first and last edge. */
@UtilityClass
public class EdgePageInfo {

    public static <T> PageInfo of(List<GenericEdge<T>> edges, boolean hasNextPage, boolean hasPreviousPage) {
        PageInfo.PageInfoBuilder info = PageInfo.builder()
                .hasNextPage(hasNextPage)
                .hasPreviousPage(hasPreviousPage);
        if (edges.isEmpty()) {
            return info.build();
        }
        String startCursor = edges.getFirst().getCursor();
        String endCursor = edges.getLast().getCursor();
        return info.startCursor(startCursor).endCursor(endCursor).build();
    }
}
