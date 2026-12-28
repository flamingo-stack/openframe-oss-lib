package com.openframe.api.mapper;

import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.audit.AuditEventCursors;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventFilterInput;
import com.openframe.api.dto.audit.AuditEventSummary;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.ParsedRelayId;
import com.openframe.graphql.relay.RelayIdCodec;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.springframework.util.StringUtils.hasText;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public abstract class GraphQLAuditEventMapper {

    private static final Set<NodeType> EVENT_NODE_TYPES = EnumSet.of(NodeType.AUDIT_EVENT, NodeType.AUDIT_EVENT_DETAILS);

    @Autowired
    private RelayIdCodec relayIdCodec;

    @Mapping(target = "actorIds", source = "filter.actorIds", qualifiedByName = "idsOfAnyType")
    @Mapping(target = "targetIds", source = "filter.targetIds", qualifiedByName = "idsOfAnyType")
    @Mapping(target = "organizationIds", source = "filter.organizationIds", qualifiedByName = "organizationIds")
    @Mapping(target = "deviceIds", source = "filter.deviceIds", qualifiedByName = "deviceIds")
    @Mapping(target = "parentEventIds", source = "filter.parentEventId", qualifiedByName = "eventIds")
    @Mapping(target = "rootEventIds", source = "filter.rootEventId", qualifiedByName = "eventIds")
    @Mapping(target = "remoteSessionIds", source = "filter.remoteSessionIds", qualifiedByName = "idsOfAnyType")
    @Mapping(target = "search", source = "search")
    @Mapping(target = "excludedTargetId", ignore = true)
    @Mapping(target = "withoutMessagesToAssistant", ignore = true)
    public abstract AuditEventFilterCriteria toFilterCriteria(AuditEventFilterInput filter, String search);

    public GenericConnection<GenericEdge<AuditEventSummary>> toConnection(GenericQueryResult<AuditEventSummary> result) {
        List<GenericEdge<AuditEventSummary>> edges = result.getItems().stream()
                .map(GraphQLAuditEventMapper::toEdge)
                .toList();
        return GenericConnection.<GenericEdge<AuditEventSummary>>builder()
                .edges(edges)
                .pageInfo(result.getPageInfo())
                .build();
    }

    private static GenericEdge<AuditEventSummary> toEdge(AuditEventSummary event) {
        return GenericEdge.<AuditEventSummary>builder().node(event).cursor(AuditEventCursors.encode(event)).build();
    }

    @Named("eventId")
    public String toEventId(String id) {
        return relayIdCodec.decodeOneOf(id, EVENT_NODE_TYPES);
    }

    @Named("eventIds")
    protected List<String> toEventIds(String id) {
        return hasText(id) ? List.of(toEventId(id)) : null;
    }

    @Named("organizationIds")
    protected List<String> toOrganizationIds(List<String> ids) {
        return relayIdCodec.decodeAll(ids, NodeType.ORGANIZATION);
    }

    @Named("deviceIds")
    protected List<String> toDeviceIds(List<String> ids) {
        return relayIdCodec.decodeAll(ids, NodeType.MACHINE);
    }

    @Named("idsOfAnyType")
    protected List<String> toIdsOfAnyType(List<String> ids) {
        return ids == null ? null : ids.stream().map(this::toIdOfAnyType).toList();
    }

    private String toIdOfAnyType(String id) {
        return relayIdCodec.parse(id).map(ParsedRelayId::getRawId).orElse(id);
    }
}
