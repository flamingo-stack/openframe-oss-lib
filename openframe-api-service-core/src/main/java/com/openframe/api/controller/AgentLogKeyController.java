package com.openframe.api.controller;

import com.openframe.audit.Audited;
import com.openframe.core.agentkey.AgentKeyResponse;
import com.openframe.core.agentkey.AgentLogKeyService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.openframe.data.document.audit.AuditAction.AGENT_LOG_KEY_VIEW;

/** The tenant's agent log key in clear: secret material, so Settings Manage (Owner and Admin by template). */
@RequiresPermission(Permissions.SETTINGS_MANAGE)
@RestController
@RequestMapping("/agent/log-key")
@RequiredArgsConstructor
public class AgentLogKeyController {

    private final AgentLogKeyService logKeyService;

    @GetMapping
    @Audited(action = AGENT_LOG_KEY_VIEW)
    public AgentKeyResponse getLogKey() {
        return logKeyService.current();
    }

}
