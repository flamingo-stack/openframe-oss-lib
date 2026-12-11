package com.openframe.api.controller;

import com.openframe.api.service.installer.InstallerDownload;
import com.openframe.api.service.installer.InstallerDownloadService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/installer")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasAuthority('ADMIN')")
@ConditionalOnProperty(name = "openframe.installer.file.url-template")
public class InstallerDownloadController {

    private final InstallerDownloadService installerDownloadService;

    @GetMapping("/download")
    public ResponseEntity<byte[]> download(@RequestParam String organizationId,
                                           @RequestParam String platform,
                                           @AuthenticationPrincipal AuthPrincipal principal) {
        if (!StringUtils.hasText(organizationId)) {
            throw new BadRequestException("organizationId must not be blank");
        }
        InstallerPlatform installerPlatform = InstallerPlatform.parse(platform)
                .orElseThrow(() -> new BadRequestException("platform must be windows or macos"));
        String userId = principal.getId();
        log.info("Installer download for organization {} on {} by user {}", organizationId, platform, userId);

        InstallerDownload download = installerDownloadService.download(organizationId, installerPlatform, userId);
        String fileName = download.fileName();
        String contentDisposition = ContentDisposition.attachment().filename(fileName).build().toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(download.content());
    }
}
