package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.*;
import com.openframe.api.dto.device.DeviceFilterOption;
import com.openframe.core.exception.BadRequestException;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.api.service.rmm.script.ScriptTagService;
import com.openframe.api.service.TagService;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;

import java.util.List;

import static com.openframe.graphql.relay.NodeType.TAG;

@RequiresPermission(Permissions.DEVICES_VIEW)
@DgsComponent
@Slf4j
@Validated
@RequiredArgsConstructor
public class TagDataFetcher {

    private final TagService tagService;
    private final ScriptTagService scriptTagService;
    private final RelayIdCodec relayIdCodec;

    @DgsQuery
    public List<Tag> tags() {
        log.debug("Fetching device tags (tenant-wide)");
        return tagService.listTags();
    }

    @DgsQuery
    public List<DeviceFilterOption> tagValueOptions(@InputArgument @NotBlank String tagKey) {
        log.debug("Fetching tag value options for key: {}", tagKey);
        return tagService.getTagValueOptions(tagKey);
    }

    @DgsQuery
    public List<Tag> tagKeySuggestions(
            @InputArgument String search,
            @InputArgument Integer limit) {
        log.debug("Autocomplete device tag keys (tenant-wide): search: {}, limit: {}", search, limit);
        return tagService.searchTagKeys(search, limit);
    }

    @DgsQuery
    public List<String> tagValueSuggestions(
            @InputArgument @NotBlank String tagKey,
            @InputArgument String search,
            @InputArgument Integer limit) {
        log.debug("Autocomplete device tag values (tenant-wide): key: {}, search: {}, limit: {}", tagKey, search, limit);
        return tagService.searchTagValues(tagKey, search, limit);
    }

    @DgsQuery
    @PreAuthorize("@tagAccess.canView(#entityType, authentication)")
    public List<Tag> tagsByEntityType(@InputArgument @NotNull TagEntityType entityType) {
        log.debug("Fetching tags for entity type: {}", entityType);
        return tagService.findByEntityType(entityType);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SCRIPT_LIBRARY_VIEW)
    public List<Tag> scriptsTags(@InputArgument Boolean archived) {
        log.debug("Fetching script tags (archived={})", archived);
        return scriptTagService.getAllTags(Boolean.TRUE.equals(archived));
    }

    @DgsMutation
    @PreAuthorize("@tagAccess.canManage(#entityType, authentication)")
    public Tag createTag(
            @InputArgument @NotBlank String key,
            @InputArgument @NotBlank String entityType,
            @InputArgument String description,
            @InputArgument String color) {
        log.info("Creating tag '{}' with entityType: {}", key, entityType);
        TagEntityType type;
        try {
            type = TagEntityType.valueOf(entityType);
        } catch (IllegalArgumentException _) {
            throw new BadRequestException("Unknown entity type: " + entityType);
        }
        return tagService.createTag(key, type, description, color);
    }

    @DgsMutation
    @PreAuthorize("@tagAccess.canManageTag(#id, authentication)")
    public Tag updateTag(
            @InputArgument @NotBlank String id,
            @InputArgument String key,
            @InputArgument String description,
            @InputArgument String color) {
        String rawId = relayIdCodec.decode(id, TAG);
        log.info("Updating tag with global ID: {}, rawId: {}", id, rawId);
        return tagService.updateTag(rawId, key, description, color);
    }

    @DgsMutation
    @PreAuthorize("@tagAccess.canManageTag(#id, authentication)")
    public boolean deleteTag(@InputArgument @NotBlank String id) {
        String rawId = relayIdCodec.decode(id, TAG);
        log.info("Deleting tag with global ID: {}, rawId: {}", id, rawId);
        tagService.deleteTag(rawId);
        return true;
    }
}
