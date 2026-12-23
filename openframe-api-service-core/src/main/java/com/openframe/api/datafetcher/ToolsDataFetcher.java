package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.*;
import com.openframe.api.dto.tool.ToolFilterInput;
import com.openframe.api.dto.tool.ToolFilterCriteria;
import com.openframe.api.dto.tool.ToolFilters;
import com.openframe.api.dto.tool.ToolList;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.GraphQLToolMapper;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.ToolService;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolCredentials;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import graphql.schema.DataFetchingFieldSelectionSet;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;

@DgsComponent
@RequiredArgsConstructor
@Slf4j
@Validated
public class ToolsDataFetcher {

    private final ToolService toolService;
    private final GraphQLToolMapper toolMapper;
    private final ApiServiceAudit apiServiceAudit;

    @DgsQuery
    @RequiresPermission(Permissions.SETTINGS_VIEW)
    public ToolList integratedTools(
            @InputArgument @Valid ToolFilterInput filter,
            @InputArgument String search,
            @InputArgument @Valid SortInput sort) {

        log.debug("Getting integrated tools with filter: {}, search: {}, sort: {}", filter, search, sort);

        ToolFilterCriteria filterOptions = toolMapper.toToolFilterCriteria(filter);
        return toolService.queryTools(filterOptions, search, sort);
    }

    @DgsData(parentType = "IntegratedTool", field = "credentials")
    public ToolCredentials credentials(DgsDataFetchingEnvironment dfe) {
        IntegratedTool tool = dfe.getSource();
        DataFetchingFieldSelectionSet selection = dfe.getSelectionSet();
        return apiServiceAudit.viewToolCredentials(tool, selection::contains);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SETTINGS_VIEW)
    public ToolFilters toolFilters() {
        log.debug("Getting available tool filters");
        return toolService.getToolFilters();
    }
} 