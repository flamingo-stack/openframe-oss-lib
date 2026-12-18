package com.openframe.api.controller;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.security.access.CallerCustomers;
import com.openframe.data.service.OrganizationService;
import com.openframe.api.dto.installer.ActiveInstallerFilesResponse;
import com.openframe.api.dto.installer.CreateInstallerLinkRequest;
import com.openframe.api.dto.installer.InstallerLinkResponse;
import com.openframe.api.dto.installer.RevokeInstallerFilesRequest;
import com.openframe.api.dto.installer.RevokedInstallerFilesResponse;
import com.openframe.api.service.installer.InstallerFilesService;
import com.openframe.api.service.installer.InstallerLink;
import com.openframe.api.service.installer.InstallerLinkService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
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
@RequiresPermission(Permissions.DEVICES_MANAGE)
@ConditionalOnProperty(name = "openframe.installer.file.url-template")
public class InstallCodeController {

    private final InstallerLinkService installerLinkService;
    private final InstallerFilesService installerFilesService;
    private final OrganizationService organizationService;

    @PostMapping("/links")
    @ResponseStatus(HttpStatus.CREATED)
    public InstallerLinkResponse createLink(@Valid @RequestBody CreateInstallerLinkRequest request,
                                            @AuthenticationPrincipal AuthPrincipal principal) {
        String organizationId = request.getOrganizationId();
        requireVisibleCustomer(organizationId);
        String email = request.getEmail();
        String userId = principal.getId();
        InstallerLink link = installerLinkService.create(organizationId, email, userId);
        String address = link.getLink();
        boolean emailed = link.isEmailed();
        return InstallerLinkResponse.builder()
                .link(address)
                .emailed(emailed)
                .build();
    }

    @PostMapping("/revoke-all")
    public RevokedInstallerFilesResponse revokeAll(@Valid @RequestBody RevokeInstallerFilesRequest request) {
        String organizationId = request.getOrganizationId();
        requireVisibleCustomer(organizationId);
        long revoked = installerFilesService.revokeAll(organizationId);
        return RevokedInstallerFilesResponse.builder()
                .revoked(revoked)
                .build();
    }

    @GetMapping("/active-files")
    public ActiveInstallerFilesResponse activeFiles(@RequestParam @NotBlank String organizationId) {
        requireVisibleCustomer(organizationId);
        long count = installerFilesService.countActive(organizationId);
        return ActiveInstallerFilesResponse.builder()
                .count(count)
                .build();
    }

    /**
     * For a person limited to some customers, the customer must be one of theirs: the read goes through the customer
     * filter, so another customer is not found, as everywhere else (design doc #55, section 5). Nothing is looked up
     * for a caller who is not limited.
     */
    private void requireVisibleCustomer(String organizationId) {
        if (CallerCustomers.restriction().isEmpty()) {
            return;
        }
        if (organizationService.getOrganizationByOrganizationId(organizationId).isEmpty()) {
            throw new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found with id: "
                    + organizationId);
        }
    }
}
