package com.openframe.api.controller;

import com.openframe.api.service.agentkey.AgentKeyService;
import com.openframe.api.service.agentkey.AgentKeyType;
import com.openframe.core.agentkey.AgentKeyResponse;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reads and rotates the tenant's agent keys: {@code /agent/keys/registration} (initialKey)
 * and {@code /agent/keys/log} (logKey). Both hand out or replace a tenant secret, so both take Settings Manage
 * (Owner and Admin by template); a technician installs agents with the installer download, which carries a
 * one-time install code instead.
 */
@RequiresPermission(Permissions.SETTINGS_MANAGE)
@RestController
@RequestMapping("/agent/keys/{type}")
@RequiredArgsConstructor
public class AgentKeyController {

    private final AgentKeyService agentKeyService;

    @GetMapping
    public AgentKeyResponse current(@PathVariable AgentKeyType type) {
        return agentKeyService.current(type);
    }

    @PostMapping("/rotate")
    @ResponseStatus(HttpStatus.CREATED)
    public AgentKeyResponse rotate(@PathVariable AgentKeyType type) {
        return agentKeyService.rotate(type);
    }
}
