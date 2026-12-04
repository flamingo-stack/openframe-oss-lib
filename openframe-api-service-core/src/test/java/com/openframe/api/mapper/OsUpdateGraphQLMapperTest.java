package com.openframe.api.mapper;

import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilterInput;
import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSeverityFilter;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import com.openframe.data.repository.rmm.osupdate.OsUpdateFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class OsUpdateGraphQLMapperTest {

    private OsUpdateGraphQLMapper mapper;
    private PageInfo pageInfo;

    @BeforeEach
    void setUp() {
        mapper = new OsUpdateGraphQLMapper();
        pageInfo = PageInfo.builder().hasNextPage(true).startCursor("cursor-1").endCursor("cursor-2").build();
    }

    @Test
    void toOsUpdateFilter_input_everyValueCarriedOver() {
        // setup
        OsUpdateFilterInput input = OsUpdateFilterInput.builder()
                .platform(OsPlatform.WINDOWS)
                .classifications(List.of(OsUpdateClassification.SECURITY))
                .severities(List.of(OsUpdateSeverityFilter.CRITICAL, OsUpdateSeverityFilter.NONE,
                        OsUpdateSeverityFilter.IMPORTANT, OsUpdateSeverityFilter.MODERATE, OsUpdateSeverityFilter.LOW))
                .search("KB5051987")
                .build();
        OsUpdateFilter expected = OsUpdateFilter.builder()
                .platform(OsPlatform.WINDOWS)
                .classifications(List.of(OsUpdateClassification.SECURITY))
                .severities(List.of(OsUpdateSeverity.CRITICAL, OsUpdateSeverity.IMPORTANT, OsUpdateSeverity.MODERATE,
                        OsUpdateSeverity.LOW))
                .withoutSeverity(true)
                .search("KB5051987")
                .build();

        // execution
        OsUpdateFilter osUpdateFilter = mapper.toOsUpdateFilter(input);

        // verifications
        assertThat(osUpdateFilter).isEqualTo(expected);
    }

    @Test
    void toOsUpdateFilter_inputWithoutSeverities_noSeverityAskedFor() {
        // setup
        OsUpdateFilterInput input = OsUpdateFilterInput.builder().search("KB5051987").build();

        // execution
        OsUpdateFilter osUpdateFilter = mapper.toOsUpdateFilter(input);

        // verifications
        assertThat(osUpdateFilter.getSeverities()).isEmpty();
        assertThat(osUpdateFilter.isWithoutSeverity()).isFalse();
    }

    @Test
    void toOsUpdateFilter_onlyNone_theUpdatesWithoutASeverityAndNoStoredSeverity() {
        // setup
        OsUpdateFilterInput input =
                OsUpdateFilterInput.builder().severities(List.of(OsUpdateSeverityFilter.NONE)).build();

        // execution
        OsUpdateFilter osUpdateFilter = mapper.toOsUpdateFilter(input);

        // verifications
        assertThat(osUpdateFilter.getSeverities()).isEmpty();
        assertThat(osUpdateFilter.isWithoutSeverity()).isTrue();
    }

    @Test
    void toOsUpdateFilter_noInput_filterThatNarrowsNothing() {
        // setup

        // execution
        OsUpdateFilter osUpdateFilter = mapper.toOsUpdateFilter(null);

        // verifications
        assertThat(osUpdateFilter).isSameAs(OsUpdateFilter.NONE);
    }

    @Test
    void toOsUpdateDeviceScope_inputWithOrganizations_scopeOfThoseOrganizations() {
        // setup
        List<String> organizationIds = List.of("org-1");
        OsUpdateFilterInput input = OsUpdateFilterInput.builder().organizationIds(organizationIds).build();
        OsUpdateDeviceScope expected = new OsUpdateDeviceScope(organizationIds);

        // execution
        OsUpdateDeviceScope osUpdateDeviceScope = mapper.toOsUpdateDeviceScope(input);

        // verifications
        assertThat(osUpdateDeviceScope).isEqualTo(expected);
    }

    @Test
    void toOsUpdateDeviceScope_noInputOrNoOrganizations_everyDevice() {
        // setup
        List<String> noOrganization = List.of();
        OsUpdateFilterInput withoutOrganizations = OsUpdateFilterInput.builder().search("KB").build();
        OsUpdateFilterInput withEmptyOrganizations =
                OsUpdateFilterInput.builder().organizationIds(noOrganization).build();

        // execution
        OsUpdateDeviceScope ofNoInput = mapper.toOsUpdateDeviceScope(null);
        OsUpdateDeviceScope ofNoOrganizations = mapper.toOsUpdateDeviceScope(withoutOrganizations);
        OsUpdateDeviceScope ofEmptyOrganizations = mapper.toOsUpdateDeviceScope(withEmptyOrganizations);

        // verifications
        assertThat(ofNoInput).isSameAs(OsUpdateDeviceScope.EVERY_DEVICE);
        assertThat(ofNoOrganizations).isSameAs(OsUpdateDeviceScope.EVERY_DEVICE);
        assertThat(ofEmptyOrganizations).isSameAs(OsUpdateDeviceScope.EVERY_DEVICE);
    }

    @Test
    void toCursorPaginationCriteria_firstAndAfter_forwardPageFromTheDecodedCursor() {
        // setup
        String after = CursorCodec.encode("1795142470000|machine-1");

        // execution
        CursorPaginationCriteria pagination = mapper.toCursorPaginationCriteria(5, after);

        // verifications
        assertThat(pagination)
                .extracting(CursorPaginationCriteria::getLimit, CursorPaginationCriteria::getCursor,
                        CursorPaginationCriteria::isBackward)
                .containsExactly(5, "1795142470000|machine-1", false);
    }

    @Test
    void toCursorPaginationCriteria_neither_firstPageOfTheDefaultSize() {
        // setup

        // execution
        CursorPaginationCriteria pagination = mapper.toCursorPaginationCriteria(null, null);

        // verifications
        assertThat(pagination)
                .extracting(CursorPaginationCriteria::getLimit, CursorPaginationCriteria::getCursor)
                .containsOnlyNulls();
    }

    @Test
    void toOsUpdateConnection_page_oneEdgePerUpdateWithItsCursorAndThePageInfoOfThePage() {
        // setup
        OsUpdateResponse first = OsUpdateResponse.builder().id("id-1").cursor("cursor-1").build();
        OsUpdateResponse second = OsUpdateResponse.builder().id("id-2").cursor("cursor-2").build();
        GenericQueryResult<OsUpdateResponse> osUpdates = GenericQueryResult.<OsUpdateResponse>builder()
                .items(List.of(first, second))
                .pageInfo(pageInfo)
                .build();

        // execution
        GenericConnection<GenericEdge<OsUpdateResponse>> connection = mapper.toOsUpdateConnection(osUpdates);

        // verifications
        assertThat(connection.getEdges())
                .extracting(GenericEdge::getNode, GenericEdge::getCursor)
                .containsExactly(tuple(first, "cursor-1"), tuple(second, "cursor-2"));
        assertThat(connection.getPageInfo()).isSameAs(pageInfo);
    }

    @Test
    void toDeviceConnection_page_oneEdgePerDeviceWithItsCursorAndThePageInfoOfThePage() {
        // setup
        OsUpdateOnDeviceResponse first = OsUpdateOnDeviceResponse.builder().machineId("machine-1").cursor("cursor-1").build();
        OsUpdateOnDeviceResponse second = OsUpdateOnDeviceResponse.builder().machineId("machine-2").cursor("cursor-2").build();
        GenericQueryResult<OsUpdateOnDeviceResponse> devices = GenericQueryResult.<OsUpdateOnDeviceResponse>builder()
                .items(List.of(first, second))
                .pageInfo(pageInfo)
                .build();

        // execution
        GenericConnection<GenericEdge<OsUpdateOnDeviceResponse>> connection = mapper.toDeviceConnection(devices);

        // verifications
        assertThat(connection.getEdges())
                .extracting(GenericEdge::getNode, GenericEdge::getCursor)
                .containsExactly(tuple(first, "cursor-1"), tuple(second, "cursor-2"));
        assertThat(connection.getPageInfo()).isSameAs(pageInfo);
    }

    @Test
    void toDeviceConnection_emptyPage_noEdges() {
        // setup
        GenericQueryResult<OsUpdateOnDeviceResponse> devices = GenericQueryResult.<OsUpdateOnDeviceResponse>builder()
                .items(List.of())
                .pageInfo(pageInfo)
                .build();

        // execution
        GenericConnection<GenericEdge<OsUpdateOnDeviceResponse>> connection = mapper.toDeviceConnection(devices);

        // verifications
        assertThat(connection.getEdges()).isEmpty();
    }

    @Test
    void toOsUpdateDeviceFilter_statusesAndOrganizations_bothKept() {
        // setup
        OsUpdateDeviceFilterInput filterInput = OsUpdateDeviceFilterInput.builder()
                .statuses(List.of(OsUpdateOnDeviceStatus.FAILED, OsUpdateOnDeviceStatus.RESTART_PENDING))
                .organizationIds(List.of("org-1"))
                .build();
        OsUpdateDeviceFilter expected = OsUpdateDeviceFilter.builder()
                .statuses(List.of(OsUpdateOnDeviceStatus.FAILED, OsUpdateOnDeviceStatus.RESTART_PENDING))
                .organizationIds(List.of("org-1"))
                .build();

        // execution
        OsUpdateDeviceFilter osUpdateDeviceFilter = mapper.toOsUpdateDeviceFilter(filterInput);

        // verifications
        assertThat(osUpdateDeviceFilter).isEqualTo(expected);
    }

    @Test
    void toOsUpdateDeviceFilter_noFilter_everyDeviceOfTheUpdate() {
        // setup
        OsUpdateDeviceFilterInput noFilter = null;

        // execution
        OsUpdateDeviceFilter osUpdateDeviceFilter = mapper.toOsUpdateDeviceFilter(noFilter);

        // verifications
        assertThat(osUpdateDeviceFilter).isSameAs(OsUpdateDeviceFilter.NONE);
    }
}
