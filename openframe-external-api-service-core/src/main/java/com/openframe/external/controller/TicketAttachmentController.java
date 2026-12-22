package com.openframe.external.controller;

import com.openframe.external.security.ApiKeyPrincipalResolver;
import com.openframe.external.service.TicketAttachmentDownloadService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tickets")
@RequiredArgsConstructor
public class TicketAttachmentController {

    private final TicketAttachmentDownloadService ticketAttachmentDownloadService;
    private final ApiKeyPrincipalResolver principalResolver;
}
