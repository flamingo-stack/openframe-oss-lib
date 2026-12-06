package com.openframe.audit.targets;

import java.util.function.Function;

public record LoadedTarget(AuditTarget<?> target, Object document, LoadedTarget owner) {

    public String tenantId() {
        return target.tenantIdOf(document);
    }

    public String name() {
        return target.nameOf(document);
    }

    public String organizationId() {
        return ownOrOwners(target.organizationIdOf(document), LoadedTarget::organizationId);
    }

    public String deviceId() {
        return ownOrOwners(target.deviceIdOf(document), LoadedTarget::deviceId);
    }

    private String ownOrOwners(String own, Function<LoadedTarget, String> field) {
        return own != null || owner == null ? own : field.apply(owner);
    }
}
