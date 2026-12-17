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
 * The tenant's agent registration secrets in clear, and a new one: secret material, so Settings Manage (Owner and
 * Admin by template). A technician adds devices with the installer download, which carries a one-time install code.
 */
@RequiresPermission(Permissions.SETTINGS_MANAGE)
@RestController
@RequestMapping("/agent/registration-secret")
@RequiredArgsConstructor
@Slf4j
public class AgentRegistrationSecretController {

    private final AgentRegistrationSecretService secretService;

    @GetMapping("/active")
    public AgentRegistrationSecretResponse getActiveSecret() {
        return secretService.getActiveSecret();
    }

    @GetMapping
    public List<AgentRegistrationSecretResponse> getAllSecrets() {
        return secretService.getAllSecrets();
    }

    @PostMapping("/generate")
    @ResponseStatus(HttpStatus.CREATED)
    public AgentRegistrationSecretResponse generateNewSecret() {
        log.info("Generating new agent registration key");
        return secretService.generateNewSecret();
    }
} 