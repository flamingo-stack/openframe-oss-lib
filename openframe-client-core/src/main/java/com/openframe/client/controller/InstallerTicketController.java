package com.openframe.client.controller;

import com.openframe.client.dto.installer.InstallerTicketRequest;
import com.openframe.client.dto.installer.InstallerTicketResponse;
import com.openframe.client.service.installer.InstallerTicketService;
import com.openframe.core.util.ClientIps;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.openframe.data.model.audit.AuditConstants.CLIENT_IP_HEADER;

@RestController
@RequestMapping("/api/installer")
@RequiredArgsConstructor
public class InstallerTicketController {

    private final InstallerTicketService installerTicketService;

    @PostMapping("/ticket")
    public InstallerTicketResponse issue(@Valid @RequestBody InstallerTicketRequest request,
                                         @RequestHeader(name = CLIENT_IP_HEADER, required = false) String edgeClientIp,
                                         HttpServletRequest servletRequest) {
        String socketAddress = servletRequest.getRemoteAddr();
        String clientIp = ClientIps.of(edgeClientIp, socketAddress);
        return installerTicketService.issue(request, clientIp);
    }
}
