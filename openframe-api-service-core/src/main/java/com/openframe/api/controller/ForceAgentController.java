package com.openframe.api.controller;

import com.openframe.api.dto.force.request.ForceClientFeatureFlagsRequest;
import com.openframe.api.dto.force.request.ForceClientUninstallRequest;
import com.openframe.api.dto.force.request.ForceToolInstallationAllRequest;
import com.openframe.api.dto.force.request.ForceToolInstallationRequest;
import com.openframe.api.dto.force.request.ForceToolReinstallationRequest;
import com.openframe.api.dto.force.response.ForceClientFeatureFlagsResponse;
import com.openframe.api.dto.force.response.ForceClientUninstallResponse;
import com.openframe.api.dto.force.response.ForceClientUpdateResponse;
import com.openframe.api.dto.force.response.ForceToolAgentInstallationResponse;
import com.openframe.api.dto.update.ForceClientUpdateRequest;
import com.openframe.api.dto.update.ForceToolAgentUpdateAllRequest;
import com.openframe.api.dto.update.ForceToolAgentUpdateRequest;
import com.openframe.api.dto.update.ForceToolAgentUpdateResponse;
import com.openframe.api.service.ForceClientFeatureFlagsService;
import com.openframe.api.service.ForceClientUninstallService;
import com.openframe.api.service.ForceClientUpdateService;
import com.openframe.api.service.ForceToolAgentUpdateService;
import com.openframe.api.service.ForceToolInstallationService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Commands sent to devices (install, update, reinstall, uninstall, feature flags), per machine or tenant-wide.
 * Admin and Owner only: a device token or any other caller is refused before a command is built.
 */
@RestController
@RequestMapping("force")
@PreAuthorize("hasAnyAuthority('ADMIN', 'OWNER')")
@RequiredArgsConstructor
public class ForceAgentController {

    private final ForceToolInstallationService toolInstallationService;
    private final ForceClientUpdateService clientUpdateService;
    private final ForceToolAgentUpdateService toolAgentUpdateService;
    private final ForceClientUninstallService clientUninstallService;
    private final ForceClientFeatureFlagsService clientFeatureFlagsService;

    @PostMapping("tool-agent/install")
    public ForceToolAgentInstallationResponse forceToolInstallation(@RequestBody ForceToolInstallationRequest request) {
        return toolInstallationService.process(request);
    }

    @PostMapping("client/update")
    public ForceClientUpdateResponse forceClientUpdate(@RequestBody ForceClientUpdateRequest request) {
        return clientUpdateService.process(request);
    }

    @PostMapping("tool-agent/update")
    public ForceToolAgentUpdateResponse forceToolAgentUpdate(@RequestBody ForceToolAgentUpdateRequest request) {
        return toolAgentUpdateService.process(request);
    }

    @PostMapping("client/uninstall")
    public ForceClientUninstallResponse forceClientUninstall(@RequestBody ForceClientUninstallRequest request) {
        return clientUninstallService.process(request);
    }

    @PostMapping("client/feature-flags")
    public ForceClientFeatureFlagsResponse forceClientFeatureFlags(@RequestBody ForceClientFeatureFlagsRequest request) {
        return clientFeatureFlagsService.process(request);
    }

    @PostMapping("client/update/all")
    public ForceClientUpdateResponse forceClientUpdateAll() {
        return clientUpdateService.processAll();
    }

    @PostMapping("tool-agent/install/all")
    public ForceToolAgentInstallationResponse forceToolInstallationAll(@RequestBody ForceToolInstallationAllRequest request) {
        return toolInstallationService.processAll(request.getToolAgentId());
    }

    @PostMapping("tool-agent/update/all")
    public ForceToolAgentUpdateResponse forceToolAgentUpdateAll(@RequestBody ForceToolAgentUpdateAllRequest request) {
        return toolAgentUpdateService.processAll(request.getToolAgentId());
    }

    @PostMapping("tool-agent/reinstall")
    public ForceToolAgentInstallationResponse forceToolReinstallation(@RequestBody ForceToolReinstallationRequest request) {
        ForceToolInstallationRequest installRequest = new ForceToolInstallationRequest();
        installRequest.setToolAgentId(request.getToolAgentId());
        installRequest.setMachineIds(request.getMachineIds());
        return toolInstallationService.processReinstall(installRequest);
    }

    @PostMapping("tool-agent/reinstall/all")
    public ForceToolAgentInstallationResponse forceToolReinstallationAll(@RequestBody ForceToolInstallationAllRequest request) {
        return toolInstallationService.processReinstallAll(request.getToolAgentId());
    }

}

