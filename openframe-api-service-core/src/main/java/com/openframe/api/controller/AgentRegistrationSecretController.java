package com.openframe.api.controller;

import com.openframe.api.dto.AgentRegistrationSecretResponse;
import com.openframe.api.service.AgentRegistrationSecretService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * The tenant's agent registration secrets in clear, and a new one. The active secret is what Add Device puts in the
 * install command, so reading it is Devices Manage, the same as install codes and the installer download. The full
 * history and a new secret stay Settings Manage (Owner and Admin by template).
 */
@RestController
@RequestMapping("/agent/registration-secret")
@RequiredArgsConstructor
@Slf4j
public class AgentRegistrationSecretController {

    private final AgentRegistrationSecretService secretService;

    @RequiresPermission(Permissions.DEVICES_MANAGE)
    @GetMapping("/active")
    public AgentRegistrationSecretResponse getActiveSecret() {
        return secretService.getActiveSecret();
    }

    @RequiresPermission(Permissions.SETTINGS_MANAGE)
    @GetMapping
    public List<AgentRegistrationSecretResponse> getAllSecrets() {
        return secretService.getAllSecrets();
    }

    @RequiresPermission(Permissions.SETTINGS_MANAGE)
    @PostMapping("/generate")
    @ResponseStatus(HttpStatus.CREATED)
    public AgentRegistrationSecretResponse generateNewSecret() {
        log.info("Generating new agent registration key");
        return secretService.generateNewSecret();
    }
} 