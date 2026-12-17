package com.openframe.external.mapper;

import com.openframe.api.dto.tool.ToolFilters;
import com.openframe.api.dto.tool.ToolList;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolUrl;
import com.openframe.external.dto.tool.*;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Maps tools for the external API. A tool's stored credentials (Fleet and other integration
 * logins and tokens) are never part of the response: any API key could otherwise read them.
 */
@Component
public class ToolMapper {

    public ToolResponse toToolResponse(IntegratedTool tool) {
        if (tool == null) {
            return null;
        }

        return ToolResponse.builder()
                .id(tool.getId())
                .name(tool.getName())
                .description(tool.getDescription())
                .icon(tool.getIcon())
                .toolUrls(toToolUrlResponseList(tool.getToolUrls()))
                .type(tool.getType())
                .toolType(tool.getToolType())
                .category(tool.getCategory())
                .platformCategory(tool.getPlatformCategory())
                .enabled(tool.isEnabled())
                .layer(tool.getLayer())
                .layerOrder(tool.getLayerOrder())
                .layerColor(tool.getLayerColor())
                .metricsPath(tool.getMetricsPath())
                .healthCheckEndpoint(tool.getHealthCheckEndpoint())
                .healthCheckInterval(tool.getHealthCheckInterval())
                .connectionTimeout(tool.getConnectionTimeout())
                .readTimeout(tool.getReadTimeout())
                .allowedEndpoints(tool.getAllowedEndpoints() != null ? List.of(tool.getAllowedEndpoints()) : null)
                .build();
    }

    public ToolsResponse toToolsResponse(ToolList result) {
        if (result == null) {
            return ToolsResponse.builder()
                    .tools(List.of())
                    .build();
        }

        List<ToolResponse> tools = result.getTools() == null ? List.of() : result.getTools().stream()
                .map(this::toToolResponse)
                .collect(Collectors.toList());

        return ToolsResponse.builder()
                .tools(tools)
                .build();
    }

    public ToolFilterResponse toToolFilterResponse(ToolFilters filters) {
        if (filters == null) {
            return new ToolFilterResponse(List.of(), List.of(), List.of());
        }

        return new ToolFilterResponse(filters.getTypes(), filters.getCategories(), filters.getPlatformCategories());
    }

    private List<ToolUrlResponse> toToolUrlResponseList(List<ToolUrl> toolUrls) {
        if (toolUrls == null) {
            return null;
        }
        return toolUrls.stream()
                .map(this::toToolUrlResponse)
                .collect(Collectors.toList());
    }

    private ToolUrlResponse toToolUrlResponse(ToolUrl toolUrl) {
        if (toolUrl == null) {
            return null;
        }
        return new ToolUrlResponse(toolUrl.getUrl(), toolUrl.getPort(), toolUrl.getType() != null ? toolUrl.getType().name() : null);
    }
}
