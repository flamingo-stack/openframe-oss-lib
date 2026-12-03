package com.openframe.api.datafetcher.rmm;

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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyDataFetcherTest {

    @Mock private OsUpdatePolicyService osUpdatePolicyService;
    @Mock private GraphQLDeviceMapper graphQLDeviceMapper;
    @InjectMocks private OsUpdatePolicyDataFetcher osUpdatePolicyDataFetcher;

    @Test
    void osUpdatePolicyAssignableDevices_pagingSearchAndSort_passedToTheServiceAndItsDevicesReturned() {
        // setup
        ConnectionArgs connectionArgs = ConnectionArgs.builder().first(20).after("cursor-1").build();
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(20).build();
        SortInput sortInput = new SortInput();
        CountedGenericQueryResult<Machine> assignableDevices = CountedGenericQueryResult.<Machine>builder().build();
        CountedGenericConnection<GenericEdge<Machine>> deviceConnection =
                CountedGenericConnection.<GenericEdge<Machine>>builder().edges(List.of()).build();
        when(graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs)).thenReturn(cursorPaginationCriteria);
        when(osUpdatePolicyService.queryAssignableDevices(cursorPaginationCriteria, "host", sortInput))
                .thenReturn(assignableDevices);
        when(graphQLDeviceMapper.toDeviceConnection(assignableDevices)).thenReturn(deviceConnection);

        // execution
        CountedGenericConnection<GenericEdge<Machine>> returned = osUpdatePolicyDataFetcher
                .osUpdatePolicyAssignableDevices(20, "cursor-1", null, null, "host", sortInput);

        // verifications
        assertThat(returned).isSameAs(deviceConnection);
    }

    @Test
    void osUpdatePolicyDeviceCounts_organizations_countsTheServiceReturnsForThem() {
        // setup
        List<String> organizationIds = List.of("org-1");
        OsUpdatePolicyDeviceCounts deviceCounts = OsUpdatePolicyDeviceCounts.builder().deviceCount(40).build();
        when(osUpdatePolicyService.countDevices(organizationIds)).thenReturn(deviceCounts);

        // execution
        OsUpdatePolicyDeviceCounts returned = osUpdatePolicyDataFetcher.osUpdatePolicyDeviceCounts(organizationIds);

        // verifications
        assertThat(returned).isSameAs(deviceCounts);
    }

    @Test
    void createOsUpdatePolicy_input_passedToTheServiceAsItIs() {
        // setup
        OsUpdatePolicyInput osUpdatePolicyInput = OsUpdatePolicyInput.builder().name("Servers").build();
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.createPolicy(osUpdatePolicyInput)).thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyDataFetcher.createOsUpdatePolicy(osUpdatePolicyInput);

        // verifications
        assertThat(created).isSameAs(osUpdatePolicyResponse);
    }
}
