package com.openframe.api.mapper;

import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventSummary;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventSearch;
import org.bson.Document;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;

import java.time.Instant;
import java.util.Map;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public abstract class AuditEventViewMapper {

    @Mapping(target = "eventId", source = "id")
    @Mapping(target = "actionLabel", source = "action", qualifiedByName = "labelOfAction")
    @Mapping(target = "targetTypeLabel", source = "targetType", qualifiedByName = "labelOfTargetType")
    public abstract AuditEventSummary toSummary(AuditEventProjection event);

    @Mapping(target = "eventId", source = "id")
    @Mapping(target = "actionLabel", source = "action", qualifiedByName = "labelOfAction")
    @Mapping(target = "targetTypeLabel", source = "targetType", qualifiedByName = "labelOfTargetType")
    @Mapping(target = "details", qualifiedByName = "fieldsOfJson")
    @Mapping(target = "changes", qualifiedByName = "fieldsOfJson")
    public abstract AuditEventDetails toDetails(AuditEventProjection event);

    @Mapping(target = "occurredFrom", source = "occurredFrom")
    @Mapping(target = "organizationIds", source = "criteria.organizationIds")
    @Mapping(target = "deviceIds", source = "criteria.deviceIds")
    @Mapping(target = "search", source = "search")
    @Mapping(target = "withDetails", constant = "false")
    @Mapping(target = "signInsOnly", constant = "false")
    public abstract AuditEventQueryFilter toQueryFilter(AuditEventFilterCriteria criteria, String tenantId,
                                                        Instant occurredFrom, AuditEventSearch search);

    @Named("labelOfAction")
    protected String labelOfAction(String action) {
        return AuditAction.labelOf(action);
    }

    @Named("labelOfTargetType")
    protected String labelOfTargetType(String targetType) {
        return AuditTargetType.labelOf(targetType);
    }

    @Named("fieldsOfJson")
    protected Map<String, Object> fieldsOfJson(String json) {
        return json == null ? null : Document.parse(json);
    }
}
