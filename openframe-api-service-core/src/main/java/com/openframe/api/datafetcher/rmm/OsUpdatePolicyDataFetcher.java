package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.mapper.OsUpdatePolicyGraphQLMapper;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;

@DgsComponent
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyDataFetcher {

    private final OsUpdatePolicyService osUpdatePolicyService;
    private final OsUpdatePolicyGraphQLMapper osUpdatePolicyGraphQLMapper;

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

    @DgsMutation
    public OsUpdatePolicyResponse createOsUpdatePolicy(@InputArgument OsUpdatePolicyInput input) {
        return osUpdatePolicyService.createPolicy(osUpdatePolicyGraphQLMapper.toCommand(input));
    }

    @DgsMutation
    public OsUpdatePolicyResponse updateOsUpdatePolicy(@InputArgument String id,
                                                       @InputArgument OsUpdatePolicyInput input) {
        return osUpdatePolicyService.updatePolicy(id, osUpdatePolicyGraphQLMapper.toCommand(input));
    }

    @DgsMutation
    public String deleteOsUpdatePolicy(@InputArgument String id) {
        osUpdatePolicyService.deletePolicy(id);
        return id;
    }
}
