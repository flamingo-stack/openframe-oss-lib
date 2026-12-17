package com.openframe.api.controller;

import com.openframe.api.service.installer.InstallerDownload;
import com.openframe.api.service.installer.InstallerDownloadService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RequiresPermission(Permissions.DEVICES_MANAGE)
@RestController
@RequestMapping("/installer")
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "openframe.installer.file.url-template")
public class InstallerDownloadController {

    private final InstallerDownloadService installerDownloadService;

    @GetMapping("/download")
    public ResponseEntity<byte[]> download(@RequestParam @NotBlank String organizationId,
                                           @RequestParam String platform,
                                           @AuthenticationPrincipal AuthPrincipal principal) {
        InstallerPlatform installerPlatform = InstallerPlatform.parse(platform)
                .orElseThrow(() -> new BadRequestException("platform must be windows or macos"));
        String userId = principal.getId();

        InstallerDownload download = installerDownloadService.download(organizationId, installerPlatform, userId);
        log.info("Installer for {} downloaded for organization {} by user {}", platform, organizationId, userId);
        String fileName = download.getFileName();
        String contentDisposition = ContentDisposition.attachment().filename(fileName).build().toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(download.getContent());
    }
}
