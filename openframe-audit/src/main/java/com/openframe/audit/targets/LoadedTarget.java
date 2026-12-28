package com.openframe.audit.targets;

import java.util.function.Function;

public record LoadedTarget(AuditTarget<?> target, Object document, LoadedTarget ticket) {

    public String tenantId() {
        return target.tenantIdOf(document);
    }

    public String name() {
        return target.nameOf(document);
    }

    public Object shown(String field) {
        return target.shownOf(field, document);
    }

    public String organizationId() {
        return ownOrTicket(target.organizationIdOf(document), LoadedTarget::organizationId);
    }

    public String deviceId() {
        return ownOrTicket(target.deviceIdOf(document), LoadedTarget::deviceId);
    }

    private String ownOrTicket(String own, Function<LoadedTarget, String> field) {
        return own != null || ticket == null ? own : field.apply(ticket);
    }
}
