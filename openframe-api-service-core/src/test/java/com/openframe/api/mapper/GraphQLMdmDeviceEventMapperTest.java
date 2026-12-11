package com.openframe.api.mapper;

import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.mdm.MdmDeviceEvent;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GraphQLMdmDeviceEventMapperTest {

    private final GraphQLMdmDeviceEventMapper mapper = new GraphQLMdmDeviceEventMapper();

    @Test
    void toConnection_keepsTheEventOrderAndThePageInfo() {
        // setup
        MdmDeviceEvent newer = MdmDeviceEvent.builder().id("evt-2").build();
        MdmDeviceEvent older = MdmDeviceEvent.builder().id("evt-1").build();
        PageInfo pageInfo = PageInfo.builder().hasNextPage(true).build();
        GenericQueryResult<MdmDeviceEvent> result = GenericQueryResult.<MdmDeviceEvent>builder()
                .items(List.of(newer, older))
                .pageInfo(pageInfo)
                .build();

        // execution
        GenericConnection<GenericEdge<MdmDeviceEvent>> connection = mapper.toConnection(result);

        // verifications
        assertThat(connection.getEdges()).extracting(GenericEdge::getNode).containsExactly(newer, older);
        assertThat(connection.getPageInfo()).isSameAs(pageInfo);
    }

    @Test
    void edgeCursor_readBackAsAfter_givesTheEventId() {
        // setup
        MdmDeviceEvent event = MdmDeviceEvent.builder().id("evt-7").build();
        GenericQueryResult<MdmDeviceEvent> result = GenericQueryResult.<MdmDeviceEvent>builder()
                .items(List.of(event))
                .pageInfo(new PageInfo())
                .build();
        String after = mapper.toConnection(result).getEdges().getFirst().getCursor();

        // execution
        CursorPaginationCriteria criteria = mapper.toCursorPaginationCriteria(10, after);

        // verifications
        assertThat(after).isNotEqualTo("evt-7");
        assertThat(criteria.getCursor()).isEqualTo("evt-7");
        assertThat(criteria.getLimit()).isEqualTo(10);
        assertThat(criteria.isBackward()).isFalse();
    }

    @Test
    void toCursorPaginationCriteria_withoutAfter_startsAtTheFirstPage() {
        // execution
        CursorPaginationCriteria criteria = mapper.toCursorPaginationCriteria(null, null);

        // verifications
        assertThat(criteria.getCursor()).isNull();
        assertThat(criteria.getLimit()).isNull();
    }
}
