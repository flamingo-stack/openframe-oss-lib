package com.openframe.client.controller;

import com.openframe.client.dto.agent.ClientSecretReplaceRequest;
import com.openframe.client.service.auth.AgentClientSecretService;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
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

import static org.springframework.util.StringUtils.hasText;

@RestController
@RequestMapping("/agent/client-secret")
@RequiredArgsConstructor
public class AgentClientSecretController {

    private static final String CLIENT_SECRET_HEADER = "X-Client-Secret";
    private static final String DEVICE_TOKEN_REQUIRED = "A device access token is required";

    private final AgentClientSecretService clientSecretService;

    @PutMapping
    public ResponseEntity<Void> replace(
            @AuthenticationPrincipal Jwt token,
            @RequestHeader(name = CLIENT_SECRET_HEADER, required = false) String currentSecret,
            @Valid @RequestBody ClientSecretReplaceRequest request
    ) {
        String machineId = machineIdOf(token);
        String newSecret = request.getClientSecret();
        clientSecretService.replace(machineId, currentSecret, newSecret);
        return ResponseEntity.ok().build();
    }

    private static String machineIdOf(Jwt token) {
        if (token == null) {
            throw new UnauthorizedException(DEVICE_TOKEN_REQUIRED);
        }
        AuthPrincipal principal = AuthPrincipal.fromJwt(token);
        if (!isDevice(principal)) {
            throw new UnauthorizedException(DEVICE_TOKEN_REQUIRED);
        }
        return principal.getMachineId();
    }

    private static boolean isDevice(AuthPrincipal principal) {
        String machineId = principal.getMachineId();
        return principal.getActorType() == ActorType.AGENT && hasText(machineId);
    }
}
