package com.openframe.api.mapper;

import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.mdm.MdmDeviceEvent;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class GraphQLMdmDeviceEventMapper {

    public CursorPaginationCriteria toCursorPaginationCriteria(Integer first, String after) {
        ConnectionArgs args = ConnectionArgs.builder().first(first).after(after).build();
        return CursorPaginationCriteria.fromConnectionArgs(args);
    }

    public GenericConnection<GenericEdge<MdmDeviceEvent>> toConnection(GenericQueryResult<MdmDeviceEvent> result) {
        List<GenericEdge<MdmDeviceEvent>> edges = result.getItems().stream()
                .map(GraphQLMdmDeviceEventMapper::toEdge)
                .toList();
        return GenericConnection.<GenericEdge<MdmDeviceEvent>>builder()
                .edges(edges)
                .pageInfo(result.getPageInfo())
                .build();
    }

    private static GenericEdge<MdmDeviceEvent> toEdge(MdmDeviceEvent event) {
        String cursor = CursorCodec.encode(event.getId());
        return GenericEdge.<MdmDeviceEvent>builder()
                .node(event)
                .cursor(cursor)
                .build();
    }
}
