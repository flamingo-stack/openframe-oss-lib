package com.openframe.api.controller;

import com.openframe.api.dto.installer.ActiveInstallerFilesResponse;
import com.openframe.api.dto.installer.CreateInstallerLinkRequest;
import com.openframe.api.dto.installer.InstallerLinkResponse;
import com.openframe.api.dto.installer.RevokeInstallerFilesRequest;
import com.openframe.api.dto.installer.RevokedInstallerFilesResponse;
import com.openframe.api.service.installer.InstallerFilesService;
import com.openframe.api.service.installer.InstallerLink;
import com.openframe.api.service.installer.InstallerLinkService;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/installer")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasAuthority('ADMIN')")
@ConditionalOnProperty(name = "openframe.installer.file.url-template")
public class InstallCodeController {

    private final InstallerLinkService installerLinkService;
    private final InstallerFilesService installerFilesService;

    @PostMapping("/links")
    @ResponseStatus(HttpStatus.CREATED)
    public InstallerLinkResponse createLink(@Valid @RequestBody CreateInstallerLinkRequest request,
                                            @AuthenticationPrincipal AuthPrincipal principal) {
        String organizationId = request.getOrganizationId();
        String email = request.getEmail();
        String userId = principal.getId();
        InstallerLink link = installerLinkService.create(organizationId, email, userId);
        String address = link.getLink();
        boolean emailed = link.isEmailed();
        log.info("Installer link created for organization {} by user {}, emailed: {}", organizationId, userId, emailed);
        return InstallerLinkResponse.builder()
                .link(address)
                .emailed(emailed)
                .build();
    }

    @PostMapping("/revoke-all")
    public RevokedInstallerFilesResponse revokeAll(@Valid @RequestBody RevokeInstallerFilesRequest request) {
        String organizationId = request.getOrganizationId();
        long revoked = installerFilesService.revokeAll(organizationId);
        return RevokedInstallerFilesResponse.builder()
                .revoked(revoked)
                .build();
    }

    @GetMapping("/active-files")
    public ActiveInstallerFilesResponse activeFiles(@RequestParam @NotBlank String organizationId) {
        long count = installerFilesService.countActive(organizationId);
        return ActiveInstallerFilesResponse.builder()
                .count(count)
                .build();
    }
}
