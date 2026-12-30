package com.openframe.api.controller;

import com.openframe.api.dto.installer.InstallerLinkInfoResponse;
import com.openframe.api.service.installer.InstallerDownload;
import com.openframe.api.service.installer.InstallerLinkFileService;
import com.openframe.api.service.installer.InstallerLinkRateLimiter;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.util.ClientIps;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.security.access.PublicOperation;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.openframe.data.model.audit.AuditConstants.CLIENT_IP_HEADER;

/** The client side of an installer link: no login, the link's token is the credential and each IP is rate limited. */
@PublicOperation(reason = "installer link download: the token is the credential, rate limited per IP")
@RestController
@RequestMapping("/installer/file")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openframe.installer.file.url-template")
public class InstallerLinkController {

    private final InstallerLinkFileService installerLinkFileService;
    private final InstallerLinkRateLimiter installerLinkRateLimiter;

    @GetMapping("/{token}/info")
    public InstallerLinkInfoResponse info(@PathVariable String token,
                                          @RequestHeader(name = CLIENT_IP_HEADER, required = false) String edgeClientIp,
                                          HttpServletRequest servletRequest) {
        checkRate(edgeClientIp, servletRequest);
        String mspName = installerLinkFileService.mspNameOf(token);
        return InstallerLinkInfoResponse.builder()
                .mspName(mspName)
                .build();
    }

    @GetMapping("/{token}")
    public ResponseEntity<byte[]> file(@PathVariable String token,
                                       @RequestParam String platform,
                                       @RequestHeader(name = CLIENT_IP_HEADER, required = false) String edgeClientIp,
                                       HttpServletRequest servletRequest) {
        checkRate(edgeClientIp, servletRequest);
        InstallerPlatform installerPlatform = InstallerPlatform.parse(platform)
                .orElseThrow(() -> new BadRequestException("platform must be windows or macos"));
        InstallerDownload download = installerLinkFileService.file(token, installerPlatform);
        return InstallerFileResponses.attachment(download);
    }

    private void checkRate(String edgeClientIp, HttpServletRequest servletRequest) {
        String socketAddress = servletRequest.getRemoteAddr();
        String clientIp = ClientIps.of(edgeClientIp, socketAddress);
        installerLinkRateLimiter.checkIp(clientIp);
    }
}
