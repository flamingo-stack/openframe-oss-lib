package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import com.openframe.data.document.device.Machine;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;

@DgsComponent
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyDataFetcher {

    private final OsUpdatePolicyService osUpdatePolicyService;
    private final GraphQLDeviceMapper graphQLDeviceMapper;

    @DgsQuery
    public List<OsUpdatePolicyResponse> osUpdatePolicies() {
        return osUpdatePolicyService.listPolicies();
    }

    @DgsQuery
    public OsUpdatePolicyResponse osUpdatePolicy(@InputArgument String id) {
        return osUpdatePolicyService.getPolicy(id);
    }

    @DgsQuery
    public OsUpdatePolicyResponse deviceOsUpdatePolicy(@InputArgument String machineId) {
        return osUpdatePolicyService.findPolicyOfDevice(machineId);
    }

    @DgsQuery
    public CountedGenericConnection<GenericEdge<Machine>> osUpdatePolicyAssignableDevices(
            @InputArgument Integer first, @InputArgument String after,
            @InputArgument Integer last, @InputArgument String before,
            @InputArgument String search, @InputArgument SortInput sort) {
        ConnectionArgs connectionArgs = ConnectionArgs.builder()
                .first(first).after(after).last(last).before(before)
                .build();
        CursorPaginationCriteria cursorPaginationCriteria = graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs);
        CountedGenericQueryResult<Machine> assignableDevices =
                osUpdatePolicyService.queryAssignableDevices(cursorPaginationCriteria, search, sort);
        return graphQLDeviceMapper.toDeviceConnection(assignableDevices);
    }

    @DgsQuery
    public OsUpdatePolicyDeviceCounts osUpdatePolicyDeviceCounts(@InputArgument List<String> organizationIds) {
        return osUpdatePolicyService.countDevices(organizationIds);
    }

    @DgsMutation
    public OsUpdatePolicyResponse createOsUpdatePolicy(@InputArgument OsUpdatePolicyInput input) {
        return osUpdatePolicyService.createPolicy(input);
    }

    @DgsMutation
    public OsUpdatePolicyResponse updateOsUpdatePolicy(@InputArgument String id,
                                                       @InputArgument OsUpdatePolicyInput input) {
        return osUpdatePolicyService.updatePolicy(id, input);
    }

    @DgsMutation
    public String deleteOsUpdatePolicy(@InputArgument String id) {
        osUpdatePolicyService.deletePolicy(id);
        return id;
    }
}
