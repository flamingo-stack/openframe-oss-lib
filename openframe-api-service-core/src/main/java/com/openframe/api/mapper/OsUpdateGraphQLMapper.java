package com.openframe.api.mapper;

import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSeverityFilter;
import com.openframe.api.dto.rmm.osupdate.OsVersionDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsVersionResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Function;

import static java.util.Objects.requireNonNullElse;
import static org.springframework.util.CollectionUtils.isEmpty;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdateGraphQLMapper {

    public OsUpdateFilter toOsUpdateFilter(OsUpdateFilterInput osUpdateFilterInput) {
        if (osUpdateFilterInput == null) {
            return OsUpdateFilter.NONE;
        }
        List<OsUpdateSeverityFilter> requestedSeverityFilters = osUpdateFilterInput.getSeverities();
        List<OsUpdateSeverityFilter> severityFilters = requireNonNullElse(requestedSeverityFilters, List.of());
        List<OsUpdateSeverity> severities = severityFilters.stream()
                .filter(severityFilter -> severityFilter != OsUpdateSeverityFilter.NONE)
                .map(OsUpdateGraphQLMapper::toSeverity)
                .toList();
        boolean withoutSeverity = severityFilters.contains(OsUpdateSeverityFilter.NONE);
        return OsUpdateFilter.builder()
                .platform(osUpdateFilterInput.getPlatform())
                .classifications(osUpdateFilterInput.getClassifications())
                .severities(severities)
                .withoutSeverity(withoutSeverity)
                .search(osUpdateFilterInput.getSearch())
                .build();
    }

    public OsUpdateDeviceFilter toOsUpdateDeviceFilter(OsUpdateDeviceFilterInput osUpdateDeviceFilterInput) {
        if (osUpdateDeviceFilterInput == null) {
            return OsUpdateDeviceFilter.NONE;
        }
        return OsUpdateDeviceFilter.builder()
                .statuses(osUpdateDeviceFilterInput.getStatuses())
                .organizationIds(osUpdateDeviceFilterInput.getOrganizationIds())
                .build();
    }

    public OsUpdateDeviceScope toOsUpdateDeviceScope(OsUpdateFilterInput osUpdateFilterInput) {
        if (osUpdateFilterInput == null || isEmpty(osUpdateFilterInput.getOrganizationIds())) {
            return OsUpdateDeviceScope.EVERY_DEVICE;
        }
        List<String> organizationIds = osUpdateFilterInput.getOrganizationIds();
        return new OsUpdateDeviceScope(organizationIds);
    }

    public CursorPaginationCriteria toCursorPaginationCriteria(Integer first, String after) {
        ConnectionArgs connectionArgs = ConnectionArgs.builder().first(first).after(after).build();
        return CursorPaginationCriteria.fromConnectionArgs(connectionArgs);
    }

    public GenericConnection<GenericEdge<OsUpdateResponse>> toOsUpdateConnection(
            GenericQueryResult<OsUpdateResponse> osUpdates) {
        return toConnection(osUpdates, OsUpdateResponse::getCursor);
    }

    public GenericConnection<GenericEdge<OsUpdateOnDeviceResponse>> toDeviceConnection(
            GenericQueryResult<OsUpdateOnDeviceResponse> devices) {
        return toConnection(devices, OsUpdateOnDeviceResponse::getCursor);
    }

    public GenericConnection<GenericEdge<OsVersionResponse>> toOsVersionConnection(
            GenericQueryResult<OsVersionResponse> osVersions) {
        return toConnection(osVersions, OsVersionResponse::getCursor);
    }

    public GenericConnection<GenericEdge<OsVersionDeviceResponse>> toOsVersionDeviceConnection(
            GenericQueryResult<OsVersionDeviceResponse> devices) {
        return toConnection(devices, OsVersionDeviceResponse::getCursor);
    }

    // WARNING: never called with NONE: no stored severity stands for it, the filter carries it as withoutSeverity.
    private static OsUpdateSeverity toSeverity(OsUpdateSeverityFilter osUpdateSeverityFilter) {
        String severityName = osUpdateSeverityFilter.name();
        return OsUpdateSeverity.valueOf(severityName);
    }

    private static <T> GenericConnection<GenericEdge<T>> toConnection(GenericQueryResult<T> queryResult,
                                                                      Function<T, String> cursorReader) {
        List<GenericEdge<T>> edges = queryResult.getItems().stream()
                .map(item -> toEdge(item, cursorReader.apply(item)))
                .toList();
        return GenericConnection.<GenericEdge<T>>builder()
                .edges(edges)
                .pageInfo(queryResult.getPageInfo())
                .build();
    }

    private static <T> GenericEdge<T> toEdge(T node, String cursor) {
        return GenericEdge.<T>builder()
                .node(node)
                .cursor(cursor)
                .build();
    }
}
