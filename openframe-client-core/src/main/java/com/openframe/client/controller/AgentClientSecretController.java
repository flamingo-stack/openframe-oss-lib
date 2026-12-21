package com.openframe.client.controller;

import com.openframe.client.dto.agent.ClientSecretReplaceRequest;
import com.openframe.client.service.auth.AgentClientSecretService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/agent/client-secret")
@RequiredArgsConstructor
public class AgentClientSecretController {

    private static final String CLIENT_SECRET_HEADER = "X-Client-Secret";

    private final AgentClientSecretService clientSecretService;

    @PutMapping
    public ResponseEntity<Void> replace(
            @AuthenticationPrincipal Jwt token,
            @RequestHeader(name = CLIENT_SECRET_HEADER, required = false) String currentSecret,
            @Valid @RequestBody ClientSecretReplaceRequest request
    ) {
        String newSecret = request.getClientSecret();
        clientSecretService.replace(token, currentSecret, newSecret);
        return ResponseEntity.ok().build();
    }
}
